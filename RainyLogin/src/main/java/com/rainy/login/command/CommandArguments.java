package com.rainy.login.command;

import com.rainy.login.config.MessageKey;

import java.util.Locale;

/**
 * 玩家命令参数数量规则。独立成纯函数，便于单元测试且避免命令层散落魔法数字。
 */
public final class CommandArguments {

    private CommandArguments() {
    }

    /**
     * @return 参数数量不正确时返回对应的用法消息；正确时返回 null
     */
    public static MessageKey usageError(String commandName, int argumentCount) {
        if (commandName == null) {
            return null;
        }
        return switch (commandName.toLowerCase(Locale.ROOT)) {
            case "login" -> argumentCount == 1 ? null : MessageKey.USAGE_LOGIN;
            case "register" -> argumentCount == 2 || argumentCount == 3 ? null : MessageKey.USAGE_REGISTER;
            case "logout" -> argumentCount == 0 ? null : MessageKey.USAGE_LOGOUT;
            case "changepassword" -> argumentCount == 3 ? null : MessageKey.USAGE_CHANGE_PASSWORD;
            default -> null;
        };
    }
}
