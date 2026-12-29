package com.digitalwallet.auth.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {
    public enum Status { ACTIVE, INACTIVE, LOCKED }
    public enum Role { USER, ADMIN }

    @Id
    @Column(name = "account_id")
    private UUID id;
    @Column(name = "full_name", nullable = false)
    private String fullName;
    private LocalDate dob;
    @Column(nullable = false, unique = true)
    private String email;
    @Column(name = "phone_number")
    private String phoneNumber;
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(name = "account_status", nullable = false)
    private Status status = Status.ACTIVE;
    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Role role = Role.USER;
    /** Incremented on every email change; OTPs issued for an older version are no longer valid. */
    @Column(name = "email_version", nullable = false)
    private int emailVersion;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Account() {}

    public Account(String fullName, LocalDate dob, String email, String phoneNumber, String passwordHash) {
        this.id = UUID.randomUUID();
        this.fullName = fullName;
        this.dob = dob;
        this.email = email;
        this.phoneNumber = phoneNumber;
        this.passwordHash = passwordHash;
    }

    /** Administrator of the admin console: no wallet, no email to verify. */
    public static Account admin(String email, String passwordHash) {
        Account a = new Account("Quản trị viên", null, email, null, passwordHash);
        a.role = Role.ADMIN;
        a.emailVerified = true;
        return a;
    }

    public void updateProfile(String fullName, LocalDate dob, String phoneNumber) {
        this.fullName = fullName;
        this.dob = dob;
        this.phoneNumber = phoneNumber;
        this.updatedAt = Instant.now();
    }

    /** UC10: a new email must be verified again. Returns true if the email actually changed. */
    public boolean changeEmail(String newEmail) {
        if (newEmail.equals(this.email)) return false;
        this.email = newEmail;
        this.emailVerified = false;
        this.emailVersion++;
        this.updatedAt = Instant.now();
        return true;
    }

    public void changePasswordHash(String hash) { this.passwordHash = hash; this.updatedAt = Instant.now(); }
    public void markEmailVerified() { this.emailVerified = true; this.updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public String getFullName() { return fullName; }
    public LocalDate getDob() { return dob; }
    public String getEmail() { return email; }
    public String getPhoneNumber() { return phoneNumber; }
    public String getPasswordHash() { return passwordHash; }
    public Status getStatus() { return status; }
    public Role getRole() { return role; }
    public boolean isEmailVerified() { return emailVerified; }
    public int getEmailVersion() { return emailVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
