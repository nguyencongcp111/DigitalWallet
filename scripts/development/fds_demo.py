#!/usr/bin/env python3
"""FDS demo and latency check on the running development stack.

    python scripts/development/fds_demo.py latency    # p50/p95/p99 of /api/v1/evaluate, rules vs model
    python scripts/development/fds_demo.py compare    # 20 fixed test-window samples: rules vs ML model
    python scripts/development/fds_demo.py live       # scenarios S1 and S6 through the real API

`compare` and `live` need FDS_MODEL_MODE=shadow (the default). Windows: set PYTHONIOENCODING=utf-8.
"""
import argparse
import csv
import json
import random
import subprocess
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import e2e_test as e2e  # noqa: E402

RESULTS = Path(__file__).resolve().parents[2] / "fraud-detection-service" / "experiments" / "results" / "wallet"
FDS = "fraud-detection-service"
CALLS, LIMIT_MS = 1000, 100
CLIENTS = (1, 4)      # one caller, then as many as Payment's core pool

# Runs inside the Docker network; the service token comes from the container environment and is never printed.
CLIENT = """
import json,os,sys,time,urllib.request
from multiprocessing import Pool
job=json.load(sys.stdin)
def send(body):
    r=urllib.request.Request(job['url'],data=json.dumps(body).encode(),
        headers={'Content-Type':'application/json','X-Service-Token':os.environ['FDS_TOKEN']})
    t=time.perf_counter()
    with urllib.request.urlopen(r,timeout=10) as resp: answer=json.load(resp)
    return {'ms':(time.perf_counter()-t)*1000,'answer':answer}
n=job['clients']
if n==1: out=[send(b) for b in job['requests']]
else:
    with Pool(n) as pool: out=pool.map(send,job['requests'],chunksize=1)
json.dump(out,sys.stdout)
"""


def docker(*args, **kw):
    return subprocess.run(["docker", "compose", *args], cwd=e2e.COMPOSE_DIR, check=True, capture_output=True, text=True,
                          encoding="utf-8", timeout=300, **kw).stdout


def evaluate(requests, host=FDS, clients=1):
    job = {"url": f"http://{host}:8000/api/v1/evaluate", "requests": requests, "clients": clients}
    return json.loads(docker("exec", "-T", FDS, "python", "-c", CLIENT, input=json.dumps(job)))


def samples():
    return json.loads((RESULTS / "demo_samples.json").read_text(encoding="utf-8"))


def latency():
    requests = [s["request"] for s in samples()]
    requests = [requests[i % len(requests)] for i in range(CALLS)]
    rows = []
    for mode in ("rules", "model"):
        name = f"fds-latency-{mode}-{uuid.uuid4().hex[:6]}"
        docker("run", "-d", "--no-deps", "--name", name, "-e", f"FDS_MODEL_MODE={mode}", FDS)
        try:
            docker("exec", "-T", FDS, "python", "-c",
                   "import sys,time,urllib.request\n"
                   "for _ in range(60):\n"
                   "    try: urllib.request.urlopen(sys.argv[1],timeout=2); break\n"
                   "    except OSError: time.sleep(1)\n"
                   "else: sys.exit('FDS did not start')", f"http://{name}:8000/health")
            evaluate(requests[:50], name)       # warm-up, not measured
            measured = [(n, evaluate(requests, name, n)) for n in CLIENTS]
        finally:
            subprocess.run(["docker", "rm", "-f", name], capture_output=True)
        for clients, answers in measured:
            used = {a["answer"]["modelName"] for a in answers}
            assert len(used) == 1 and ("rule" in min(used)) == (mode == "rules"), used
            ms = sorted(a["ms"] for a in answers)
            q = lambda p: round(ms[min(len(ms) - 1, int(p * len(ms)))], 2)
            rows.append({"mode": mode, "model": min(used), "clients": clients, "calls": len(ms), "p50_ms": q(.5),
                         "p95_ms": q(.95), "p99_ms": q(.99)})
            print(rows[-1])
    with open(RESULTS / "latency.csv", "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, rows[0], lineterminator="\n")
        w.writeheader()
        w.writerows(rows)
    path = RESULTS / "decision.json"
    decision = json.loads(path.read_text(encoding="utf-8"))
    p95 = next(r["p95_ms"] for r in rows if r["mode"] == "model" and r["clients"] == 1)      # criterion fixed in the plan
    decision["latency_p95_ms"] = p95
    decision["adopted"] = decision["beats_rules"] and p95 < LIMIT_MS
    path.write_text(json.dumps(decision, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"p95 {p95} ms (limit {LIMIT_MS}) -> adopted = {decision['adopted']}")


def compare():
    rows = samples()
    answers = [a["answer"] for a in evaluate([r["request"] for r in rows])]
    if not all(a["shadow"] for a in answers):
        sys.exit("no shadow score: is FDS_MODEL_MODE=shadow?")
    print(f"{'Mẫu':<13}{'Số tiền':>13}  {'Luật':<13}{'Mô hình':<13}Lý do của mô hình")
    for r, a in zip(rows, answers):
        s = a["shadow"]
        print(f"{r['scenario']:<13}{r['request']['amount']:>13,.0f}  {a['riskLevel'] + ' ' + format(a['riskScore'], '.2f'):<13}"
              f"{s['riskLevel'] + ' ' + format(s['riskScore'], '.2f'):<13}{', '.join(s['reasons'])}")
    for label, wanted in (("Gian lận bị xếp HIGH", True), ("Bình thường bị xếp HIGH", False)):
        group = [a for r, a in zip(rows, answers) if r["fraud"] is wanted]
        print(f"{label}: luật {sum(a['riskLevel'] == 'HIGH' for a in group)}/{len(group)}, "
              f"mô hình {sum(a['shadow']['riskLevel'] == 'HIGH' for a in group)}/{len(group)}")


def new_user(name, deposit=0):
    email = f"demo.{uuid.uuid4().hex[:10]}@example.test"
    s, r = e2e.call("POST", "/api/auth/register", {"fullName": name, "dob": "1999-05-20", "email": email,
                                                   "phoneNumber": "0901234567", "password": e2e.TEST_PASSWORD})
    assert s == 201, r
    user = {"email": email, "token": r["accessToken"], "name": name}
    s, r = e2e.call("POST", "/api/auth/verify-email", {"code": e2e.mail_code(email)}, token=user["token"])
    assert s == 200, r
    user["wallet"] = e2e.call("GET", "/api/wallets/me", token=user["token"])[1]["walletNumber"]
    if deposit:
        s, bank = e2e.call("POST", "/api/bank-accounts", {"bankCode": "TCB", "accountNumber": str(random.randint(10**10, 10**11 - 1))},
                           token=user["token"])
        assert s in (200, 201), bank
        _, tx, _ = e2e.create_and_confirm(user, "/api/deposits", {"linkedBankAccountId": bank["linkedBankAccountId"], "amount": deposit})
        assert tx["status"] == "COMPLETED", tx
    return user


def live():
    plans = (("S1 rút cạn nhanh", 45_000_000, [20_000_000, 15_000_000, 9_000_000]),
             ("S6 chia nhỏ dưới ngưỡng", 30_000_000, [4_900_000] * 5))
    for title, deposit, amounts in plans:
        victim, mule = new_user("Demo Nạn Nhân", deposit), new_user("Demo Người Nhận")
        print(f"\n== {title}")
        for amount in amounts:
            s, tx, _ = e2e.create_and_confirm(victim, "/api/transfers", {"receiverWalletNumber": mule["wallet"], "amount": amount})
            assert s == 200, tx
            row = e2e.risk_evaluations(tx["transactionId"])[-1]
            print(f"{amount:>12,}  luật {row['risk_level']:<7}{row['risk_score']:<7} mô hình {str(row['shadow_level']):<7}"
                  f"{row['shadow_score']}  → {tx['status']}  [{row['shadow_reasons']}]")
            if tx["status"] == "PENDING_STEP_UP":      # the thief knows the password in this scenario
                e2e.call("POST", f"/api/transactions/{tx['transactionId']}/step-up",
                         {"method": "PASSWORD", "password": e2e.TEST_PASSWORD}, token=victim["token"])
                e2e.wait_final(victim, tx["transactionId"], until=("COMPLETED", "FAILED"))


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("step", choices=["latency", "compare", "live"])
    {"latency": latency, "compare": compare, "live": live}[ap.parse_args().step]()
