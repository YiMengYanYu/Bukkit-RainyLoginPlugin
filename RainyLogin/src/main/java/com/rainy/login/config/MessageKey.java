package com.rainy.login.config;

/**
 * 所有玩家/管理员可见消息的键与内置中文回退文本。
 * 即使 messages.yml 缺少某项，也能给出明确提示。
 */
public enum MessageKey {
    PLAYER_ONLY("error.player-only", "&c该命令只能由玩家执行。"),
    NOT_READY("error.not-ready", "&c登录系统尚未就绪，请稍后重试。"),
    STORAGE_ERROR("error.storage", "&c数据存储出现异常，请联系管理员查看控制台。"),
    INVENTORY_PRIVACY_UNAVAILABLE("error.inventory-privacy-unavailable", "&c服务器暂时无法安全隐藏背包数据，已断开连接以保护账号物品，请联系管理员。"),
    NO_PERMISSION("error.no-permission", "&c你没有权限执行此操作。"),

    USAGE_LOGIN("command.usage.login", "&e用法：/login <密码>"),
    USAGE_REGISTER("command.usage.register", "&e用法：/register <密码> <确认密码> [验证码（首次注册必填）]"),
    USAGE_LOGOUT("command.usage.logout", "&e用法：/logout"),
    USAGE_CHANGE_PASSWORD("command.usage.changepassword", "&e用法：/changepassword <旧密码> <新密码> <确认新密码>"),

    LOGIN_SUCCESS("login.success", "&a登录成功，欢迎回来，&e{player}&a！"),
    LOGIN_PASSWORD_WRONG("login.password-wrong", "&c密码错误，还可以尝试 &e{attempts} &c次。"),
    LOGIN_COOLDOWN("login.cooldown", "&e操作过于频繁，请在 &c{seconds} &e秒后重试。"),
    LOGIN_LOCKED("login.locked", "&c登录失败次数过多，请在 &e{seconds} &c秒后重试。"),
    LOGIN_LOCKED_LIFTED("login.locked-lifted", "&a登录限制已解除，请重新登录。"),
    LOGIN_ALREADY_LOGGED("login.already-logged", "&e你已经登录，无需重复登录。"),
    LOGIN_NEED_REGISTER("login.need-register", "&e该账号尚未注册，请先使用 /register <密码> <确认密码> 注册。"),
    LOGIN_PROCESSING("login.processing", "&e正在验证，请稍候……"),
    LOGIN_ACCOUNT_UNAVAILABLE("login.account-unavailable", "&c账号数据尚未加载完成，请稍后重试。"),
    LOGIN_MUST_CHANGE("login.must-change", "&e你的密码已被管理员重置，请尽快使用 /changepassword 修改密码。"),
    LOGIN_PROMPT("login.prompt", "&e请使用 &a/login <密码> &e登录。"),
    REGISTER_PROMPT("register.prompt", "&e该账号尚未注册，请使用 &a/register <密码> <确认密码> &e注册。"),
    REGISTER_PROMPT_CAPTCHA("register.prompt-captcha", "&e该账号尚未注册，请查看你手上的验证码地图，然后输入 &a/register <密码> <确认密码> <验证码>&e。"),
    REGISTER_CAPTCHA_REQUIRED("register.captcha-required", "&e首次注册需要填写验证码，请查看手上的地图：&a/register <密码> <确认密码> <验证码>"),
    REGISTER_CAPTCHA_WRONG("register.captcha-wrong", "&c验证码错误，还可以尝试 &e{attempts} &c次。"),
    REGISTER_CAPTCHA_EXPIRED("register.captcha-expired", "&e验证码已过期，已为你刷新验证码，请查看手上的新地图。"),
    REGISTER_CAPTCHA_EXHAUSTED("register.captcha-exhausted", "&c验证码错误次数过多，已为你刷新验证码，请查看手上的新地图。"),
    REGISTER_SUCCESS("register.success", "&a注册成功，已自动为你登录，欢迎来到服务器！"),
    REGISTER_DISABLED("register.disabled", "&c服务器当前已关闭注册功能。"),
    REGISTER_ALREADY_REGISTERED("register.already-registered", "&e该账号已经注册，请直接登录。"),
    REGISTER_MISMATCH("register.mismatch", "&c两次输入的密码不一致。"),
    REGISTER_PROCESSING("register.processing", "&e正在完成注册，请稍候……"),
    AUTO_LOGIN_SESSION("login.auto-session", "&a已通过有效会话自动登录。"),
    AUTO_LOGIN_IP("login.auto-ip", "&a已通过已绑定的登录 IP 自动登录。"),
    LOGOUT_SUCCESS("logout.success", "&e你已安全注销，请重新登录。"),
    LOGOUT_DISABLED("logout.disabled", "&c服务器当前不允许主动注销。"),
    LOGOUT_NOT_LOGGED("logout.not-logged", "&e你当前尚未登录。"),
    CHANGE_PASSWORD_SUCCESS("changepassword.success", "&a密码修改成功，请妥善保管新密码。"),
    CHANGE_PASSWORD_OLD_WRONG("changepassword.old-wrong", "&c旧密码不正确，密码未修改。"),
    CHANGE_PASSWORD_NOT_LOGGED("changepassword.not-logged", "&e请先登录后再修改密码。"),
    CHANGE_PASSWORD_PROCESSING("changepassword.processing", "&e正在修改密码，请稍候……"),
    CHANGE_PASSWORD_SAME_AS_OLD("changepassword.same-as-old", "&c新密码不能与旧密码相同。"),
    CHANGE_PASSWORD_MISMATCH("changepassword.mismatch", "&c两次输入的新密码不一致。"),

    PASSWORD_TOO_SHORT("password.too-short", "&c密码长度不能少于 &e{min} &c位，且不能超过 &e{max} &c位。"),
    PASSWORD_TOO_LONG("password.too-long", "&c密码长度不能超过 &e{max} &c位。"),
    PASSWORD_MISSING_DIGIT("password.missing-digit", "&c密码必须包含至少一个数字。"),
    PASSWORD_MISSING_LETTER("password.missing-letter", "&c密码必须包含至少一个字母。"),
    PASSWORD_MISSING_UPPERCASE("password.missing-uppercase", "&c密码必须包含至少一个大写字母。"),
    PASSWORD_MISSING_LOWERCASE("password.missing-lowercase", "&c密码必须包含至少一个小写字母。"),
    PASSWORD_MISSING_SPECIAL("password.missing-special", "&c密码必须包含至少一个特殊字符。"),
    PASSWORD_REPEATED_CHARS("password.repeated-chars", "&c密码不能包含连续重复的字符。"),
    PASSWORD_SEQUENTIAL("password.sequential", "&c密码不能包含 &e{length} &c位及以上简单连续字符（例如 1234、abcd）。"),
    PASSWORD_BANNED("password.banned", "&c该密码过于常见或已被禁用，请更换其他密码。"),

    PROTECTION_DENIED("protection.denied", "&c请先完成登录后再进行游戏。"),
    PROTECTION_COMMAND_DENIED("protection.command-denied", "&c登录前只能使用登录/注册相关命令。"),
    PROTECTION_TIMEOUT_KICK("protection.timeout", "&c登录超时，你已被移出服务器。"),
    PROTECTION_REMINDER("protection.reminder", "&e请登录 &7(剩余 {seconds} 秒)"),
    CAPTCHA_LOCKED("captcha.locked", "&e请先完成地图验证码注册，验证期间暂时锁定物品栏与手持操作。"),
    PRIVACY_INVENTORY_LOCKED("privacy.inventory-locked", "&c登录前背包内容不可见，也无法操作物品栏；请先完成登录。"),
    WHITELIST_KICK("whitelist.kick", "&c你尚未加入服务器账号白名单。"),
    LOGIN_NAME_INVALID("login.name-invalid", "&c你的玩家名称不符合服务器要求，请修改后重试。"),

    ADMIN_HELP("admin.help", "&6===== RainyLogin 管理命令 =====\n&e/rainylogin help &7- 显示此帮助\n&e/rainylogin reload &7- 重载配置\n&e/rainylogin info &7- 查看运行状态\n&e/rainylogin status [玩家] &7- 查看在线登录状态\n&e/rainylogin player <玩家> &7- 查看账号详情\n&e/rainylogin unregister <玩家> &7- 注销玩家账号\n&e/rainylogin resetpassword <玩家> &7- 重置为临时密码\n&e/rainylogin whitelist add/remove/list [玩家] &7- 管理白名单\n&e/rainylogin backup &7- 立即创建数据库备份"),
    ADMIN_INFO("admin.info", "&6RainyLogin &e{version}\n&7运行状态：&f{ready}\n&7存储类型：&f{storage}\n&7活跃会话：&f{sessions}\n&7白名单数量：&f{whitelist}"),
    ADMIN_STATUS_SELF("admin.status-self", "&7你的登录状态：&e{state}&7；连续失败：&e{failures}&7 次；剩余限制：&e{remaining}&7 秒。"),
    ADMIN_STATUS_OTHER("admin.status-other", "&7玩家 &e{player}&7：状态 &e{state}&7；连续失败 &e{failures}&7 次；剩余限制 &e{remaining}&7 秒；{registered}"),
    ADMIN_STATUS_REGISTERED("admin.status.registered", "&a已注册"),
    ADMIN_STATUS_UNREGISTERED("admin.status.unregistered", "&c未注册"),
    ADMIN_PLAYER_INFO("admin.player-info", "&6===== 玩家账号：{player} =====\n&7UUID：&f{uuid}\n&7当前状态：&f{state}\n&7注册时间：&f{registered_at}\n&7最近登录：&f{last_login}\n&7最近 IP：&f{last_ip}\n&7登录次数：&f{login_count}\n&7下次登录需改密：&f{must_change}\n&7上次位置：&f{last_location}"),
    ADMIN_PLAYER_NOT_FOUND("admin.player-not-found", "&c未找到该玩家或账号：&e{player}"),
    ADMIN_TARGET_REQUIRED("admin.target-required", "&c请指定目标玩家。"),
    ADMIN_TARGET_OFFLINE("admin.target-offline", "&c目标玩家不在线。"),
    ADMIN_UNREGISTER_SUCCESS("admin.unregister-success", "&a已注销玩家 &e{player} &a的账号，相关会话已清除。"),
    ADMIN_UNREGISTER_NOTIFY("admin.unregister-notify", "&c你的账号已被管理员注销，请重新注册。"),
    ADMIN_RESET_SUCCESS("admin.reset-success", "&a已重置玩家 &e{player} &a的密码。临时密码：&f{password}\n&7请通过安全渠道告知玩家，并提醒其登录后立即修改。"),
    ADMIN_RESET_NOTIFY("admin.reset-notify", "&c你的密码已被管理员重置，请使用临时密码重新登录后立即修改。"),
    ADMIN_RESET_CONSOLE("admin.reset-console", "&c为保护临时密码不进入控制台日志，resetpassword 只能在游戏内由管理员执行。"),
    ADMIN_RELOAD_SUCCESS("admin.reload-success", "&a配置重载完成。"),
    ADMIN_RELOAD_FAILED("admin.reload-failed", "&c配置重载失败，已保留旧配置：&f{error}"),
    ADMIN_BACKUP_SUCCESS("admin.backup-success", "&a备份创建成功：&f{file}"),
    ADMIN_BACKUP_FAILED("admin.backup-failed", "&c备份创建失败，请查看控制台日志。"),
    ADMIN_BACKUP_UNSUPPORTED("admin.backup-unsupported", "&e当前数据库类型不支持 SQLite 文件备份，已跳过。"),
    ADMIN_WHITELIST_ADDED("admin.whitelist-added", "&a已将 &e{player} &a加入账号白名单。"),
    ADMIN_WHITELIST_REMOVED("admin.whitelist-removed", "&e已将 &e{player} &e移出账号白名单。"),
    ADMIN_WHITELIST_NOT_FOUND("admin.whitelist-not-found", "&c白名单中不存在玩家：&e{player}"),
    ADMIN_WHITELIST_USAGE("admin.whitelist-usage", "&e用法：/rainylogin whitelist add <玩家> | remove <玩家> | list"),
    ADMIN_WHITELIST_LIST_HEADER("admin.whitelist-list-header", "&6白名单列表（共 {count} 人）："),
    ADMIN_WHITELIST_LIST_ENTRY("admin.whitelist-list-entry", "&7- &f{player} &8(由 {added_by} 添加于 {added_at})"),
    ADMIN_WHITELIST_LIST_EMPTY("admin.whitelist-list-empty", "&7白名单当前为空。"),
    ADMIN_UNKNOWN_SUBCOMMAND("admin.unknown-subcommand", "&c未知的子命令，请使用 /rainylogin help 查看帮助。");

    private final String path;
    private final String defaultText;

    MessageKey(String path, String defaultText) {
        this.path = path;
        this.defaultText = defaultText;
    }

    public String path() {
        return path;
    }

    public String defaultText() {
        return defaultText;
    }
}
