package com.digitalwallet.auth.domain;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OtpChallengeRepository extends JpaRepository<OtpChallenge, UUID> {

    /** Latest challenge for one business object, row-locked so a code can only be consumed once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select c from OtpChallenge c
        where c.accountId = :accountId and c.purpose = :purpose
          and c.referenceType = :referenceType and c.referenceId = :referenceId
        order by c.createdAt desc limit 1""")
    Optional<OtpChallenge> lockLatest(@Param("accountId") UUID accountId,
                                      @Param("purpose") OtpChallenge.Purpose purpose,
                                      @Param("referenceType") OtpChallenge.ReferenceType referenceType,
                                      @Param("referenceId") String referenceId);

    @Query("""
        select c from OtpChallenge c
        where c.accountId = :accountId and c.purpose = :purpose
          and c.referenceType = :referenceType and c.referenceId = :referenceId
        order by c.createdAt desc limit 1""")
    Optional<OtpChallenge> findLatest(@Param("accountId") UUID accountId,
                                      @Param("purpose") OtpChallenge.Purpose purpose,
                                      @Param("referenceType") OtpChallenge.ReferenceType referenceType,
                                      @Param("referenceId") String referenceId);

    /** Challenges of the same business object issued for previous email versions, newest first (audit BH-12). */
    @Query("""
        select c from OtpChallenge c
        where c.accountId = :accountId and c.purpose = :purpose
          and c.referenceType = :referenceType and c.referenceId = :referenceId and c.emailVersion < :emailVersion
        order by c.createdAt desc""")
    List<OtpChallenge> findOlderVersions(@Param("accountId") UUID accountId,
                                         @Param("purpose") OtpChallenge.Purpose purpose,
                                         @Param("referenceType") OtpChallenge.ReferenceType referenceType,
                                         @Param("referenceId") String referenceId,
                                         @Param("emailVersion") int emailVersion,
                                         org.springframework.data.domain.Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select c from OtpChallenge c
        where c.purpose = :purpose and c.referenceType = :referenceType and c.referenceId = :referenceId
          and c.status = com.digitalwallet.auth.domain.OtpChallenge.Status.AVAILABLE""")
    List<OtpChallenge> lockAvailable(@Param("purpose") OtpChallenge.Purpose purpose,
                                     @Param("referenceType") OtpChallenge.ReferenceType referenceType,
                                     @Param("referenceId") String referenceId);

    /** A2/A4: an email change invalidates every code still usable (email and transaction OTPs). */
    @Modifying(flushAutomatically = true)
    @Query("""
        update OtpChallenge c set c.status = com.digitalwallet.auth.domain.OtpChallenge.Status.INVALIDATED
        where c.accountId = :accountId
          and c.status in (com.digitalwallet.auth.domain.OtpChallenge.Status.AVAILABLE,
                           com.digitalwallet.auth.domain.OtpChallenge.Status.EXPIRED)""")
    int invalidateAllUsable(@Param("accountId") UUID accountId);
}
