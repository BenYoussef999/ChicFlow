import com.chicflow.tunisia.network.VerificationInfo;
import com.chicflow.tunisia.utils.OtpCode;

import org.json.JSONObject;

/**
 * Tests of the app's side of the email verification (plain Java, no phone needed):
 *  - OtpCode: what the user types
 *  - VerificationInfo: how the app reads the server's answers
 * The JSON strings were captured from the real register.php / resend_otp.php (backend/tests/otp_test.php tests the server).
 */
public class OtpClientTest {

    static int passed = 0, failed = 0;

    static void check(boolean ok, String label) {
        if (ok) { passed++; System.out.println("  PASS  " + label); }
        else { failed++; System.out.println("  FAIL  " + label); }
    }

    static JSONObject data(String json) throws Exception {
        return new JSONObject(json).optJSONObject("data");
    }

    public static void main(String[] args) throws Exception {
        System.out.println("\n== The code the user types ==");
        check(OtpCode.isValid("123456") && OtpCode.isValid("000000") && OtpCode.isValid("007042"), "6 digits are valid, leading zeros included");
        check(!OtpCode.isValid("12345") && !OtpCode.isValid("1234567") && !OtpCode.isValid("") && !OtpCode.isValid(null), "5 or 7 digits, empty, null -> invalid");
        check(!OtpCode.isValid("12345a") && !OtpCode.isValid("abcdef") && !OtpCode.isValid("12 456") && !OtpCode.isValid("١٢٣٤٥٦") && !OtpCode.isValid("12.456"), "letters, spaces, other digit alphabets, dots -> invalid");
        check(OtpCode.clean("123 456").equals("123456") && OtpCode.clean(" 123-456 ").equals("123456") && OtpCode.clean(null).equals(""), "clean() removes spaces and dashes (a pasted code still works)");
        check(OtpCode.isValid(OtpCode.clean("123 456")) && !OtpCode.isValid(OtpCode.clean("12 34 5")), "cleaned codes are validated after cleaning");

        System.out.println("\n== Reading the server answers ==");
        VerificationInfo v = VerificationInfo.fromRegisterJson(
                data("{\"success\":true,\"data\":{\"verification_required\":true,\"email\":\"cap11586@example.com\",\"email_sent\":true,\"retry_after\":2,\"expires_in_minutes\":10}}"), "typed@x.tn");
        check(v != null && v.email.equals("cap11586@example.com") && v.emailSent && v.retryAfterSeconds == 2 && v.expiresInMinutes == 10, "the real register answer is read correctly");
        v = VerificationInfo.fromRegisterJson(data("{\"success\":true,\"data\":{\"verification_required\":true,\"email_sent\":false}}"), "typed@x.tn");
        check(v != null && v.email.equals("typed@x.tn") && !v.emailSent && v.retryAfterSeconds == VerificationInfo.DEFAULT_RETRY_SECONDS, "no email in the answer -> the typed one; email_sent false; default countdown");
        check(VerificationInfo.fromRegisterJson(data("{\"success\":true,\"data\":{\"token\":\"abc\",\"user\":{\"id\":1}}}"), "a@b.tn") == null, "a normal login answer (verification off) -> null: the app logs in");
        check(VerificationInfo.fromRegisterJson(data("{\"success\":true,\"data\":{\"verification_required\":false}}"), "a@b.tn") == null && VerificationInfo.fromRegisterJson(null, "a@b.tn") == null, "verification_required false / no data -> null");
        check(VerificationInfo.fromRegisterJson(data("{\"success\":true,\"data\":{\"verification_required\":true,\"retry_after\":0}}"), "a@b.tn").retryAfterSeconds == 1
                && VerificationInfo.fromRegisterJson(data("{\"success\":true,\"data\":{\"verification_required\":true,\"retry_after\":-5}}"), "a@b.tn").retryAfterSeconds == 1, "a countdown below 1 second becomes 1 second");
        check(VerificationInfo.fromRegisterJson(data("{\"success\":true,\"data\":{\"verification_required\":true,\"retry_after\":99999}}"), "a@b.tn").retryAfterSeconds == 3600, "a countdown is never longer than an hour");
        check(VerificationInfo.retryAfterFromResendJson(data("{\"success\":true,\"data\":{\"sent\":true,\"retry_after\":2}}")) == 2
                && VerificationInfo.retryAfterFromResendJson(null) == VerificationInfo.DEFAULT_RETRY_SECONDS
                && VerificationInfo.retryAfterFromResendJson(data("{\"success\":true,\"data\":{\"sent\":true}}")) == VerificationInfo.DEFAULT_RETRY_SECONDS, "resend answer: seconds to wait (default when missing)");

        System.out.println("\n" + (failed == 0 ? "ALL " + passed + " OTP CLIENT CHECKS PASSED" : failed + " FAILED, " + passed + " passed"));
        System.exit(failed == 0 ? 0 : 1);
    }
}
