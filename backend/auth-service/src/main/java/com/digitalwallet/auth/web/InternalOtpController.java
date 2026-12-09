package com.digitalwallet.auth.web;

import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.domain.OtpChallenge.Purpose;
import com.digitalwallet.auth.domain.OtpChallenge.ReferenceType;
import com.digitalwallet.auth.service.OtpChallengeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * Payment Service asks Auth Service to create (UC12) and verify (UC13) OTP challenges for transactions.
 * Verification always answers 200 with the result so the caller decides what it means for the transaction.
 */
@RestController
@RequestMapping("/internal/otp-challenges")
public class InternalOtpController {
    public record IssueRequest(@NotNull UUID accountId, @NotNull Purpose purpose, @NotNull ReferenceType referenceType,
                               @NotBlank String referenceId, @Size(max = 300) String summary) {}
    public record VerifyRequest(@NotNull UUID accountId, @NotNull Purpose purpose, @NotNull ReferenceType referenceType,
                                @NotBlank String referenceId, @NotBlank String code) {}

    private final OtpChallengeService otp;

    public InternalOtpController(OtpChallengeService otp) { this.otp = otp; }

    @PostMapping
    public OtpChallengeService.Issued issue(@Valid @RequestBody IssueRequest r) {
        requireTransactionPurpose(r.purpose());
        return otp.issue(r.accountId(), r.purpose(), r.referenceType(), r.referenceId(), r.summary());
    }

    @PostMapping("/verify")
    public OtpChallengeService.Verification verify(@Valid @RequestBody VerifyRequest r) {
        requireTransactionPurpose(r.purpose());
        return otp.verify(r.accountId(), r.purpose(), r.referenceType(), r.referenceId(), r.code(), null);
    }

    /** Email verification is only reachable through the user's own /api/auth/verify-email flow. */
    private static void requireTransactionPurpose(Purpose p) {
        if (p == Purpose.EMAIL_VERIFICATION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OTP_PURPOSE", "Mục đích không hỗ trợ qua API nội bộ");
        }
    }
}
