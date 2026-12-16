package com.rainy.login.config;

import java.util.List;

/**
 * config.yml 的强类型快照。重载时整体替换引用，监听器在每次事件中读取最新值。
 */
public record AppConfig(
        Auth auth,
        Protection protection,
        Captcha captcha,
        Privacy privacy,
        Session session,
        IpLogin ipLogin,
        Whitelist whitelist,
        Failure failure,
        Security security,
        Logging logging,
        Backup backup,
        Performance performance
) {

    public static AppConfig defaults() {
        return new AppConfig(Auth.defaults(), Protection.defaults(), Captcha.defaults(), Privacy.defaults(), Session.defaults(),
                IpLogin.defaults(), Whitelist.defaults(), Failure.defaults(), Security.defaults(),
                Logging.defaults(), Backup.defaults(), Performance.defaults());
    }

    public record Auth(boolean allowRegistration, boolean allowLogout, int loginTimeoutSeconds,
                       boolean hideJoinMessage) {
        public static Auth defaults() {
            return new Auth(true, true, 60, false);
        }
    }

    public record Protection(
            boolean preventMovement,
            boolean preventJump,
            boolean preventBlockBreak,
            boolean preventBlockPlace,
            boolean preventContainerOpen,
            boolean preventInventoryClick,
            boolean preventCrafting,
            boolean preventItemUse,
            boolean preventItemDrop,
            boolean preventItemPickup,
            boolean preventAttack,
            boolean preventDamage,
            boolean preventEntityInteraction,
            boolean preventChat,
            boolean enforceCommandWhitelist,
            String commandBypassPermission,
            List<String> commandWhitelist,
            boolean teleportToSpawn,
            boolean restoreLastLocation,
            boolean invulnerable,
            boolean reminderEnabled,
            int reminderIntervalSeconds
    ) {
        public Protection {
            commandWhitelist = commandWhitelist == null ? List.of() : List.copyOf(commandWhitelist);
            commandBypassPermission = commandBypassPermission == null ? "" : commandBypassPermission;
        }

        public static Protection defaults() {
            return new Protection(true, true, true, true, true, true, true, true, true, true,
                    true, true, true, true, true, "rainylogin.protection.command-bypass",
                    List.of("login", "l", "register", "reg"), true, true, true, true, 15);
        }
    }

    public record Session(boolean enabled, int lifetimeMinutes, boolean bindIp,
                          boolean allowConcurrentLogin, boolean logoutClearsSession,
                          int cleanupIntervalMinutes) {
        public static Session defaults() {
            return new Session(false, 30, true, false, true, 10);
        }
    }

    public record Captcha(boolean enabled, int length, int expireSeconds, int maxAttempts,
                          int cooldownMillis) {
        public static Captcha defaults() {
            return new Captcha(true, 5, 60, 3, 600);
        }
    }

    public record Privacy(boolean hideInventoryUntilLogin) {
        public static Privacy defaults() {
            return new Privacy(true);
        }
    }

    public record IpLogin(boolean enabled, boolean allowMultipleAccounts,
                          boolean requireReverifyOnIpChange, boolean recordLastIp) {
        public static IpLogin defaults() {
            return new IpLogin(false, true, true, true);
        }
    }

    public record Whitelist(boolean enabled) {
        public static Whitelist defaults() {
            return new Whitelist(false);
        }
    }

    public record Failure(int maxFailures, int attemptCooldownMillis, int failureCooldownSeconds,
                          int lockoutSeconds, int failureExpirySeconds) {
        public static Failure defaults() {
            return new Failure(5, 800, 3, 300, 600);
        }
    }

    public record Security(int hashIterations, boolean validatePlayerNames, String playerNamePattern) {
        public static Security defaults() {
            return new Security(600_000, true, "^[A-Za-z0-9_]{2,16}$");
        }
    }

    public record Logging(boolean debug, boolean auditFile) {
        public static Logging defaults() {
            return new Logging(false, true);
        }
    }

    public record Backup(boolean enabled, int intervalMinutes, int maxBackups,
                         boolean backupOnShutdown, String folder) {
        public static Backup defaults() {
            return new Backup(true, 360, 10, true, "backups");
        }
    }

    public record Performance(int asyncThreads) {
        public static Performance defaults() {
            return new Performance(2);
        }
    }
}
