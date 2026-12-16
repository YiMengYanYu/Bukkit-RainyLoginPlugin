package com.rainy.login.config;

/**
 * 配置文件缺失、语法错误或关键字段非法时抛出，由启动/重载流程转成中文日志。
 */
public final class ConfigException extends Exception {

    private final String fileName;

    public ConfigException(String fileName, String message, Throwable cause) {
        super(message, cause);
        this.fileName = fileName;
    }

    public ConfigException(String fileName, String message) {
        this(fileName, message, null);
    }

    public String fileName() {
        return fileName;
    }

    @Override
    public String getMessage() {
        return "[" + fileName + "] " + super.getMessage();
    }
}
