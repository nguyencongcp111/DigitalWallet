# 06 — Remediation Roadmap

Đợt audit này **không sửa code**. Lộ trình đề xuất theo mức độ và phụ thuộc.

## Giai đoạn 1 — Ngay (trước khi mở stack ra ngoài máy dev) — **đã khắc phục trên nhánh `fix/audit-high-findings`**

| Ưu tiên | Finding | Việc cần làm | Regression test |
|---|---|---|---|
| 1 ✅ | BH-02 | Sửa `InternalTokenFilter` ở Auth và Wallet: kiểm tra theo đường dẫn đã chuẩn hoá hoặc dùng Spring Security `requestMatchers` + `StrictHttpFirewall`; tách mạng nội bộ; token riêng từng service | MockMvc: `;params`, `%69`, `//`, chữ hoa → 403 khi thiếu token |
| 2 ✅ | BH-03 | Bỏ giá trị mặc định secret, fail-fast khi dùng giá trị mẫu; bind 8080/3000 vào `127.0.0.1`; cân nhắc RS256 | Test khởi động thiếu secret; test token ký bằng secret mẫu → 401 |
| 3 ✅ | BH-01 | Giữ chỗ hạn mức (tính PENDING_OTP) + kiểm tra lại nguyên tử trước PROCESSING | Integration: N giao dịch pending vượt hạn mức; song song 2 xác nhận |

## Giai đoạn 2 — Ngắn hạn — **đã khắc phục trên nhánh `fix/audit-phase2`** (quyết định: `docs/overview/update/Update_21_Dec_26.md`)

| Finding | Việc cần làm | Regression test |
|---|---|---|
| ✅ BH-04 | Kiểm tra chặt kết quả FDS (enum không phân biệt hoa thường, score ∈ [0,1], level khớp ngưỡng); không hợp lệ ⇒ `NOT_EVALUATED` + fallback | Unit `RiskPolicy`; FDS stub trả `high`, `CRITICAL`, `LOW/0.99` |
| ✅ BH-05 | Đánh dấu feature thiếu; fallback/step-up khi thiếu số dư cho giao dịch lớn | WalletClient stub timeout ⇒ step-up hoặc `NOT_EVALUATED` |
| ✅ BH-06 | Rate limit theo IP + (email, IP), backoff thay vì khoá cứng | Sai từ IP A không chặn IP B |
| ✅ BH-08 | Trả `PROCESSING` sớm (202) hoặc ngân sách timeout < gateway; frontend tải lại trạng thái khi 5xx/504 | Wallet stub chậm 15s ⇒ API < 20s |
| ✅ BH-13 | Giới hạn số lần thực thi lại, backoff, trạng thái cần xử lý thủ công + cảnh báo | Refund stub lỗi ⇒ sau N lần chuyển trạng thái cần xử lý |
| ✅ BH-15 | `@Size` + whitelist `method`; cắt `riskReasons` | `method` 31 ký tự ⇒ 400 |

## Giai đoạn 3 — Trung hạn / thiết kế — **đã khắc phục trên nhánh `fix/audit-phase3`** (BH-07 theo phương án B: nhập lại mật khẩu)

| Finding | Việc cần làm |
|---|---|
| BH-07 | Step-up thật (nhập lại mật khẩu / WebAuthn — phương án C) khi thoát chế độ mô phỏng |
| BH-11 | Logout server + `token_version`; vô hiệu token khi đổi mật khẩu / email; TTL ngắn + refresh token |
| BH-14 | Kiểm tra trạng thái liên kết khi thực thi nạp tiền; huỷ giao dịch nạp đang chờ khi huỷ liên kết |
| BH-16 | Khoá phân tán cho reconciler (`SKIP LOCKED` / ShedLock); ngưỡng > tổng timeout |
| BH-17 | Xác thực FDS/BPS; tắt endpoint dev ngoài môi trường dev |
| BH-09, BH-10, BH-12, BH-18 | Sửa mã lỗi (400 thay 401, 404 thay 500), chặn traversal ở gateway, thông báo OTP cũ, rate limit đăng ký |
| BH-19 | Chốt business rule (email đã xác minh có bắt buộc để giao dịch?, logout) và cập nhật tài liệu / class diagram |

## Kiểm soát bổ sung đề xuất

- **Đối soát chéo Payment ↔ Ledger** định kỳ: mọi `ledger_postings.transaction_id` phải có `transactions` COMPLETED tương
  ứng và ngược lại (BH-02 hiện tạo được posting "mồ côi" mà kiểm tra integrity hiện tại không phát hiện).
- Bổ sung các PoC trong `bug-hunting/poc/` thành test tự động (E2E hoặc integration) sau khi sửa.
