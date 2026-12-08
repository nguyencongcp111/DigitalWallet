package com.digitalwallet.payment.client;

/** The remote service understood the request and refused it (4xx with a business code). */
public class RemoteBusinessException extends RuntimeException {
    private final int status;
    private final String code;

    public RemoteBusinessException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() { return status; }
    public String getCode() { return code; }
}
