package com.digitalwallet.payment.client;

/** Timeout, connection error or 5xx: the outcome of the remote call is unknown. */
public class RemoteUnavailableException extends RuntimeException {
    public RemoteUnavailableException(String service, Throwable cause) {
        super(service + " unavailable: " + cause.getMessage(), cause);
    }
}
