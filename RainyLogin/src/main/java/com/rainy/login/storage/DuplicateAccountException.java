package com.rainy.login.storage;

public final class DuplicateAccountException extends StorageException {

    public DuplicateAccountException(String message, Throwable cause) {
        super(message, cause);
    }
}
