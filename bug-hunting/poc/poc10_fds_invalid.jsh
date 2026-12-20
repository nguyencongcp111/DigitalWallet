// PoC10 — how Payment's RiskPolicy treats FDS answers that are "EVALUATED" but malformed / inconsistent.
// Run with jshell against the compiled payment-service classes (no running service involved).
import com.digitalwallet.payment.client.FdsClient.EvaluationResponse;
import com.digitalwallet.payment.service.RiskPolicy;
import java.math.BigDecimal;
import java.util.*;
UUID id = UUID.randomUUID();
Object[][] cases = {
  {"HIGH", "0.95"}, {"high", "0.95"}, {"CRITICAL", "0.99"}, {"LOW", "0.99"}, {"MEDIUM", "1.70"}, {"LOW", "-1"}, {" HIGH", "0.9"}
};
for (Object[] c : cases) {
  var r = new EvaluationResponse(id, "EVALUATED", new BigDecimal((String) c[1]), (String) c[0], "m", "1", List.of());
  var a = RiskPolicy.fromFds(r);
  System.out.println("riskLevel=" + String.format("%-9s", "'" + c[0] + "'") + " score=" + String.format("%-5s", c[1]) + " -> stepUpRequired=" + a.stepUpRequired() + " recordedLevel=" + a.riskLevel());
}
/exit
