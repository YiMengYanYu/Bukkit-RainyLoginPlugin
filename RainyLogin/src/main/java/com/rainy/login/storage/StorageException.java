package com.rainy.login.storage;

/**
 * 存储层统一运行时异常，业务层只需处理这一种异常并转化为中文提示。
 */
public class StorageException extends RuntimeException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public StorageException(String message) {
        super(message);
    }
}
