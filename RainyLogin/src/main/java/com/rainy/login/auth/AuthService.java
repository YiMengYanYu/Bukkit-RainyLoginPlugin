package com.rainy.login.auth;

import com.rainy.login.RainyLoginPlugin;
import com.rainy.login.captcha.CaptchaResult;
import com.rainy.login.captcha.CaptchaService;
import com.rainy.login.captcha.CaptchaVerification;
import com.rainy.login.config.AppConfig;
import com.rainy.login.config.ConfigManager;
import com.rainy.login.config.MessageKey;
import com.rainy.login.config.Messages;
import com.rainy.login.model.PlayerAccount;
import com.rainy.login.model.PlayerLocation;
import com.rainy.login.privacy.InventoryPrivacyService;
import com.rainy.login.security.LoginFailureGuard;
import com.rainy.login.security.PasswordHasher;
import com.rainy.login.security.PasswordPolicy;
import com.rainy.login.service.AuditLogger;
import com.rainy.login.session.SessionService;
import com.rainy.login.storage.AccountCache;
import com.rainy.login.storage.AccountRepository;
import com.rainy.login.storage.DuplicateAccountException;
import com.rainy.login.storage.StorageException;
import com.rainy.login.util.AsyncExecutor;
import com.rainy.login.util.RandomPasswords;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 登录业务唯一入口：注册、登录、注销、改密、会话恢复、管理操作。
 * 主线程只做状态判断与 Bukkit 交互；密码哈希、数据库、会话镜像全部在 UUID 分片线程执行。
 */
public final class AuthService {

    private static final DateTimeFormatter ADMIN_TIME = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final RainyLoginPlugin plugin;
    private final ConfigManager configManager;
    private final AccountRepository accountRepository;
    private final AccountCache accountCache;
    private final PasswordHasher passwordHasher;
    private final LoginFailureGuard failureGuard;
    private final AuthStateService authStates;
    private final SessionService sessionService;
    private final CaptchaService captchaService;
    private final InventoryPrivacyService inventoryPrivacyService;
    private final AsyncExecutor async;
    private final AuditLogger audit;
    private final Logger logger;

    public AuthService(RainyLoginPlugin plugin, ConfigManager configManager,
                       AccountRepository accountRepository, AccountCache accountCache,
                       PasswordHasher passwordHasher, LoginFailureGuard failureGuard,
                       AuthStateService authStates, SessionService sessionService,
                       CaptchaService captchaService,
                       InventoryPrivacyService inventoryPrivacyService,
                       AsyncExecutor async, AuditLogger audit, Logger logger) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.accountRepository = accountRepository;
        this.accountCache = accountCache;
        this.passwordHasher = passwordHasher;
        this.failureGuard = failureGuard;
        this.authStates = authStates;
        this.sessionService = sessionService;
        this.captchaService = captchaService;
        this.inventoryPrivacyService = inventoryPrivacyService;
        this.async = async;
        this.audit = audit;
        this.logger = logger;
    }

    public boolean isAuthenticated(UUID uuid) {
        return authStates.isAuthenticated(uuid);
    }

    public AuthState authState(UUID uuid) {
        return authStates.state(uuid);
    }

    public LoginFailureGuard.Decision inspectFailure(UUID uuid) {
        return failureGuard.inspect(uuid, configManager.config().failure());
    }

    public int failureCount(UUID uuid) {
        return failureGuard.failures(uuid);
    }

    // ------------------------------------------------------------------
    // 玩家进入/退出/关闭
    // ------------------------------------------------------------------

    public void handleJoin(Player player) {
        UUID uuid = player.getUniqueId();
        String ip = ipOf(player);
        PlayerSession session = authStates.beginJoin(uuid, ip);
        prepareProtected(player, session);
        scheduleProtectionTasks(player, session);
        if (configManager.config().privacy().hideInventoryUntilLogin()) {
            inventoryPrivacyService.hide(player);
            // 原版/其他插件可能在 PlayerJoinEvent 之后才发送真实背包同步，下一 tick 再发一次空背包
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!plugin.isEnabled() || !authStates.isCurrent(uuid, session.generation())) {
                    return;
                }
                AuthState state = authStates.state(uuid);
                if (state != null && state != AuthState.UNREGISTERED && state != AuthState.AUTHENTICATED) {
                    Player online = Bukkit.getPlayer(uuid);
                    if (online != null && online.isOnline()) {
                        inventoryPrivacyService.hide(online);
                    }
                }
            });
        }
        String name = player.getName();
        async.execute(uuid, () -> loadJoinAsync(uuid, session.generation(), name, ip));
    }

    private void loadJoinAsync(UUID uuid, long generation, String playerName, String ip) {
        try {
            PlayerAccount account = accountCache.get(uuid).orElse(null);
            if (account == null) {
                Optional<PlayerAccount> found = accountRepository.findById(uuid);
                if (found.isPresent()) {
                    account = found.get();
                    accountCache.put(uuid, account);
                }
            }
            if (account == null) {
                sync(() -> {
                    if (!authStates.isCurrent(uuid, generation)) {
                        return;
                    }
                    Player online = Bukkit.getPlayer(uuid);
                    if (online == null || !authStates.setState(uuid, generation, AuthState.UNREGISTERED)) {
                        return;
                    }
                    inventoryPrivacyService.reveal(online);
                    if (configManager.config().captcha().enabled()) {
                        captchaService.issue(online);
                        messages().send(online, MessageKey.REGISTER_PROMPT_CAPTCHA);
                    } else {
                        messages().send(online, MessageKey.REGISTER_PROMPT);
                    }
                });
                return;
            }

            boolean sessionLogin;
            try {
                sessionLogin = sessionService.restoreBlocking(uuid, ip);
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "恢复玩家会话时发生异常，将回退为密码登录：" + e.getMessage());
                sessionLogin = false;
            }
            boolean ipLogin = !sessionLogin && ipLoginAllowed(account, ip, uuid);
            if (sessionLogin || ipLogin) {
                PlayerAccount updated = recordLogin(account, playerName, ip);
                MessageKey successKey = sessionLogin ? MessageKey.AUTO_LOGIN_SESSION
                        : MessageKey.AUTO_LOGIN_IP;
                sync(() -> finishJoinAuthenticated(uuid, generation, updated, successKey));
                return;
            }

            AppConfig.Failure failureSettings = configManager.config().failure();
            LoginFailureGuard.Decision decision = failureGuard.inspect(uuid, failureSettings);
            AuthState nextState = decision.status() == LoginFailureGuard.Status.LOCKED
                    ? AuthState.RESTRICTED : AuthState.UNAUTHENTICATED;
            sync(() -> {
                if (!authStates.isCurrent(uuid, generation)) {
                    return;
                }
                Player online = Bukkit.getPlayer(uuid);
                if (online == null || !authStates.setState(uuid, generation, nextState)) {
                    return;
                }
                inventoryPrivacyService.hide(online);
                messages().send(online, MessageKey.LOGIN_PROMPT);
                if (nextState == AuthState.RESTRICTED) {
                    messages().send(online, MessageKey.LOGIN_LOCKED,
                            "seconds", secondsCeil(decision.remainingMillis()));
                    scheduleUnlock(uuid, generation, decision.remainingMillis());
                }
            });
        } catch (StorageException e) {
            logStorageError("加载玩家 " + playerName + " 的账号数据失败", e);
            sync(() -> {
                if (!authStates.isCurrent(uuid, generation)) {
                    return;
                }
                Player online = Bukkit.getPlayer(uuid);
                if (online == null) {
                    return;
                }
                authStates.setState(uuid, generation, AuthState.UNAUTHENTICATED);
                messages().send(online, MessageKey.STORAGE_ERROR);
            });
        } catch (RuntimeException e) {
            logger.log(Level.SEVERE, "加载玩家 " + playerName + " 的登录流程发生未预期异常："
                    + e.getMessage(), debugEnabled() ? e : null);
            sync(() -> {
                if (!authStates.isCurrent(uuid, generation)) {
                    return;
                }
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    authStates.setState(uuid, generation, AuthState.UNAUTHENTICATED);
                    messages().send(online, MessageKey.STORAGE_ERROR);
                }
            });
        }
    }

    private void finishJoinAuthenticated(UUID uuid, long generation, PlayerAccount account,
                                         MessageKey successKey) {
        if (!authStates.isCurrent(uuid, generation)) {
            return;
        }
        Player online = Bukkit.getPlayer(uuid);
        if (online == null) {
            return;
        }
        if (!authStates.setState(uuid, generation, AuthState.AUTHENTICATED)) {
            return;
        }
        PlayerSession session = authStates.current(uuid).orElse(null);
        activateEffects(online, session, account, successKey);
    }

    private boolean ipLoginAllowed(PlayerAccount account, String ip, UUID uuid) {
        AppConfig.IpLogin ipConfig = configManager.config().ipLogin();
        if (!ipConfig.enabled() || !ipConfig.recordLastIp()) {
            return false;
        }
        String lastIp = account.lastIp();
        if (lastIp == null || lastIp.isBlank()) {
            return false;
        }
        if (!lastIp.equals(ip) && ipConfig.requireReverifyOnIpChange()) {
            return false;
        }
        if (!ipConfig.allowMultipleAccounts() && accountRepository.existsOtherAccountWithIp(ip, uuid)) {
            return false;
        }
        return true;
    }

    private PlayerAccount recordLogin(PlayerAccount account, String name, String ip) {
        AppConfig.IpLogin ipConfig = configManager.config().ipLogin();
        String storedIp = ipConfig.recordLastIp() ? ip : null;
        Instant now = Instant.now();
        try {
            accountRepository.updateLogin(account.uuid(), name, now, storedIp);
            PlayerAccount updated = account.withLogin(name, now, storedIp, account.loginCount() + 1);
            accountCache.put(account.uuid(), updated);
            return updated;
        } catch (StorageException e) {
            logger.warning("更新玩家登录记录失败，不影响本次已完成的密码验证：" + e.getMessage());
            return account;
        }
    }

    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        captchaService.discard(uuid);
        inventoryPrivacyService.discard(uuid);
        PlayerSession session = authStates.current(uuid).orElse(null);
        if (session == null) {
            return;
        }
        authStates.remove(uuid, session.generation());
        cancelTasks(session);

        PlayerAccount cached = accountCache.get(uuid).orElse(null);
        boolean wasAuthenticated = session.state() == AuthState.AUTHENTICATED;
        PlayerAccount updated = cached;
        PlayerLocation location = null;
        if (wasAuthenticated && cached != null) {
            location = toLocation(player.getLocation());
            updated = cached.withLocation(location);
            accountCache.put(uuid, updated);
        }
        if (cached == null) {
            return;
        }
        final PlayerLocation savedLocation = location;
        final PlayerAccount expected = updated;
        final PlayerAccount toRemove = cached;
        async.execute(uuid, () -> {
            if (savedLocation != null && wasAuthenticated) {
                try {
                    accountRepository.updateLocation(uuid, savedLocation);
                } catch (StorageException e) {
                    logger.warning("保存玩家退出位置失败：" + e.getMessage());
                }
            }
            if (expected != toRemove) {
                accountCache.remove(uuid, expected);
            }
            accountCache.remove(uuid, toRemove);
        });
    }

    /**
     * 插件关闭时由主线程调用：取消任务、提交在线玩家位置保存，并清空所有内存状态。
     */
    public void prepareShutdown() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            PlayerSession session = authStates.current(uuid).orElse(null);
            if (session != null) {
                cancelTasks(session);
            }
            if (session != null && session.state() == AuthState.AUTHENTICATED) {
                PlayerAccount cached = accountCache.get(uuid).orElse(null);
                if (cached != null) {
                    PlayerLocation location = toLocation(player.getLocation());
                    PlayerAccount updated = cached.withLocation(location);
                    accountCache.put(uuid, updated);
                    async.execute(uuid, () -> {
                        try {
                            accountRepository.updateLocation(uuid, location);
                        } catch (StorageException e) {
                            logger.warning("关闭时保存玩家位置失败：" + e.getMessage());
                        }
                    });
                }
            }
        }
        captchaService.releaseAll();
        inventoryPrivacyService.revealAll();
        authStates.clear();
        sessionService.clearMemory();
        accountCache.clear();
    }

    /**
     * 热重载 privacy.hide-inventory-until-login 后，按当前在线玩家认证状态重新同步客户端背包。
     * 只发送客户端数据包，不修改服务端背包。
     */
    public void refreshInventoryPrivacy() {
        boolean enabled = configManager.config().privacy().hideInventoryUntilLogin();
        for (Player player : Bukkit.getOnlinePlayers()) {
            AuthState state = authStates.state(player.getUniqueId());
            if (state == null) {
                continue;
            }
            if (!enabled || state == AuthState.AUTHENTICATED || state == AuthState.UNREGISTERED) {
                inventoryPrivacyService.reveal(player);
            } else {
                inventoryPrivacyService.hide(player);
            }
        }
    }

    // ------------------------------------------------------------------
    // 玩家命令业务
    // ------------------------------------------------------------------

    public void register(Player player, String password, String confirmPassword, String captchaCode) {
        UUID uuid = player.getUniqueId();
        PlayerSession session = authStates.current(uuid).orElse(null);
        if (session == null) {
            messages().send(player, MessageKey.NOT_READY);
            return;
        }
        AuthState current = session.state();
        if (!configManager.config().auth().allowRegistration()) {
            messages().send(player, MessageKey.REGISTER_DISABLED);
            return;
        }
        if (current == AuthState.AUTHENTICATED) {
            messages().send(player, MessageKey.LOGIN_ALREADY_LOGGED);
            return;
        }
        if (current == AuthState.AUTHENTICATING) {
            messages().send(player, MessageKey.REGISTER_PROCESSING);
            return;
        }
        if (current != AuthState.UNREGISTERED) {
            messages().send(player, MessageKey.REGISTER_ALREADY_REGISTERED);
            return;
        }
        if (!password.equals(confirmPassword)) {
            messages().send(player, MessageKey.REGISTER_MISMATCH);
            return;
        }
        PasswordPolicy policy = configManager.passwordPolicy();
        PasswordPolicy.Result validation = policy.validate(password);
        if (!validation.valid()) {
            sendPolicyFailure(player, validation);
            return;
        }
        if (configManager.config().captcha().enabled()) {
            if (captchaCode == null || captchaCode.isBlank()) {
                boolean issued = captchaService.ensurePresent(player);
                messages().send(player, issued
                        ? MessageKey.REGISTER_PROMPT_CAPTCHA : MessageKey.REGISTER_CAPTCHA_REQUIRED);
                return;
            }
            CaptchaVerification verification = captchaService.verifyAndConsume(uuid, captchaCode);
            switch (verification.result()) {
                case OK -> captchaService.restoreAfterVerification(player);
                case INVALID -> {
                    messages().send(player, MessageKey.REGISTER_CAPTCHA_WRONG,
                            "attempts", verification.attemptsRemaining());
                    return;
                }
                case COOLDOWN -> {
                    messages().send(player, MessageKey.LOGIN_COOLDOWN,
                            "seconds", secondsCeil(verification.cooldownRemainingMillis()));
                    return;
                }
                case EXPIRED -> {
                    captchaService.issue(player);
                    messages().send(player, MessageKey.REGISTER_CAPTCHA_EXPIRED);
                    return;
                }
                case EXHAUSTED -> {
                    captchaService.issue(player);
                    messages().send(player, MessageKey.REGISTER_CAPTCHA_EXHAUSTED);
                    return;
                }
                case MISSING -> {
                    boolean issued = captchaService.ensurePresent(player);
                    messages().send(player, issued
                            ? MessageKey.REGISTER_PROMPT_CAPTCHA : MessageKey.REGISTER_CAPTCHA_REQUIRED);
                    return;
                }
            }
        }
        long generation = session.generation();
        int operation = authStates.beginOperation(uuid, generation, AuthState.UNREGISTERED);
        if (operation < 0 || !authStates.setState(uuid, generation, AuthState.UNREGISTERED,
                AuthState.AUTHENTICATING)) {
            if (operation >= 0) {
                authStates.finishOperation(uuid, generation, operation);
            }
            messages().send(player, MessageKey.REGISTER_PROCESSING);
            return;
        }
        String playerName = player.getName();
        String ip = session.ip();
        async.execute(uuid, () -> registerAsync(uuid, generation, operation,
                playerName, ip, password));
    }

    private void registerAsync(UUID uuid, long generation, int operation,
                               String playerName, String ip, String password) {
        if (!authStates.isOperationValid(uuid, generation, operation)) {
            return;
        }
        try {
            String hash = passwordHasher.hash(password);
            PlayerAccount account = new PlayerAccount(uuid, playerName, hash, Instant.now(),
                    null, null, 0, false, null);
            accountRepository.insert(account);
            accountCache.put(uuid, account);
            final PlayerAccount loggedIn = recordLogin(account, playerName, ip);
            sessionService.createBlocking(uuid, ip);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                if (!authStates.setState(uuid, generation, AuthState.AUTHENTICATED)) {
                    authStates.finishOperation(uuid, generation, operation);
                    return;
                }
                authStates.finishOperation(uuid, generation, operation);
                PlayerSession current = authStates.current(uuid).orElse(null);
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    activateEffects(online, current, loggedIn, MessageKey.REGISTER_SUCCESS);
                }
            });
        } catch (DuplicateAccountException e) {
            Optional<PlayerAccount> loaded = Optional.empty();
            try {
                loaded = accountRepository.findById(uuid);
            } catch (StorageException ignored) {
                // 数据库异常时仍安全回到未注册状态，由用户下一步重试
            }
            final Optional<PlayerAccount> existing = loaded;
            final boolean hasExisting = existing.isPresent();
            existing.ifPresent(account -> accountCache.put(uuid, account));
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                AuthState nextState = hasExisting ? AuthState.UNAUTHENTICATED : AuthState.UNREGISTERED;
                authStates.setState(uuid, generation, AuthState.AUTHENTICATING, nextState);
                authStates.finishOperation(uuid, generation, operation);
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    if (hasExisting) {
                        inventoryPrivacyService.hide(online);
                    } else {
                        inventoryPrivacyService.reveal(online);
                    }
                    messages().send(online, MessageKey.REGISTER_ALREADY_REGISTERED);
                    if (hasExisting) {
                        messages().send(online, MessageKey.LOGIN_PROMPT);
                    } else if (configManager.config().captcha().enabled()) {
                        captchaService.issue(online);
                        messages().send(online, MessageKey.REGISTER_PROMPT_CAPTCHA);
                    }
                }
            });
        } catch (StorageException e) {
            logStorageError("注册写入失败：" + playerName, e);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                authStates.setState(uuid, generation, AuthState.AUTHENTICATING, AuthState.UNREGISTERED);
                authStates.finishOperation(uuid, generation, operation);
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    inventoryPrivacyService.reveal(online);
                    messages().send(online, MessageKey.STORAGE_ERROR);
                    if (configManager.config().captcha().enabled()) {
                        captchaService.issue(online);
                        messages().send(online, MessageKey.REGISTER_PROMPT_CAPTCHA);
                    }
                }
            });
        } catch (RuntimeException e) {
            logger.log(Level.SEVERE, "注册流程发生未预期异常：" + playerName + "，" + e.getMessage(),
                    debugEnabled() ? e : null);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                authStates.setState(uuid, generation, AuthState.AUTHENTICATING, AuthState.UNREGISTERED);
                authStates.finishOperation(uuid, generation, operation);
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    inventoryPrivacyService.reveal(online);
                    messages().send(online, MessageKey.STORAGE_ERROR);
                    if (configManager.config().captcha().enabled()) {
                        captchaService.issue(online);
                        messages().send(online, MessageKey.REGISTER_PROMPT_CAPTCHA);
                    }
                }
            });
        }
    }

    public void login(Player player, String password) {
        UUID uuid = player.getUniqueId();
        PlayerSession session = authStates.current(uuid).orElse(null);
        if (session == null) {
            messages().send(player, MessageKey.NOT_READY);
            return;
        }
        AuthState current = session.state();
        if (current == AuthState.AUTHENTICATED) {
            messages().send(player, MessageKey.LOGIN_ALREADY_LOGGED);
            return;
        }
        if (current == AuthState.AUTHENTICATING) {
            messages().send(player, MessageKey.LOGIN_PROCESSING);
            return;
        }
        if (current == AuthState.UNREGISTERED) {
            messages().send(player, MessageKey.LOGIN_NEED_REGISTER);
            return;
        }
        if (current != AuthState.UNAUTHENTICATED && current != AuthState.RESTRICTED) {
            messages().send(player, MessageKey.LOGIN_PROCESSING);
            return;
        }
        AppConfig.Failure failureSettings = configManager.config().failure();
        LoginFailureGuard.Decision decision = failureGuard.tryAcquire(uuid, failureSettings);
        if (decision.status() == LoginFailureGuard.Status.LOCKED) {
            messages().send(player, MessageKey.LOGIN_LOCKED,
                    "seconds", secondsCeil(decision.remainingMillis()));
            return;
        }
        if (decision.status() == LoginFailureGuard.Status.COOLDOWN) {
            messages().send(player, MessageKey.LOGIN_COOLDOWN,
                    "seconds", secondsCeil(decision.remainingMillis()));
            return;
        }
        PlayerAccount account = accountCache.get(uuid).orElse(null);
        if (account == null) {
            messages().send(player, MessageKey.LOGIN_ACCOUNT_UNAVAILABLE);
            return;
        }

        long generation = session.generation();
        AuthState previousState = current;
        int operation = authStates.beginOperation(uuid, generation,
                AuthState.UNAUTHENTICATED, AuthState.RESTRICTED);
        if (operation < 0 || !authStates.setState(uuid, generation, previousState,
                AuthState.AUTHENTICATING)) {
            if (operation >= 0) {
                authStates.finishOperation(uuid, generation, operation);
            }
            messages().send(player, MessageKey.LOGIN_PROCESSING);
            return;
        }
        String ip = session.ip();
        async.execute(uuid, () -> loginAsync(player, uuid, generation, operation,
                password, account, ip, failureSettings));
    }

    private void loginAsync(Player player, UUID uuid, long generation, int operation,
                            String password, PlayerAccount account, String ip,
                            AppConfig.Failure failureSettings) {
        if (!authStates.isOperationValid(uuid, generation, operation)) {
            return;
        }
        try {
            boolean matches = passwordHasher.verify(password, account.passwordHash());
            if (!matches) {
                LoginFailureGuard.Failure failure = failureGuard.recordFailure(uuid, failureSettings);
                if (failure.locked()) {
                    logger.warning("玩家 " + account.name() + " 连续登录失败 " + failure.failures()
                            + " 次，已临时限制登录。");
                } else if (debugEnabled()) {
                    logger.info("玩家 " + account.name() + " 登录失败（连续第 " + failure.failures() + " 次）");
                }
                sync(() -> {
                    if (!authStates.isOperationValid(uuid, generation, operation)) {
                        return;
                    }
                    AuthState nextState = failure.locked() ? AuthState.RESTRICTED : AuthState.UNAUTHENTICATED;
                    if (!authStates.setState(uuid, generation, AuthState.AUTHENTICATING, nextState)) {
                        authStates.finishOperation(uuid, generation, operation);
                        return;
                    }
                    authStates.finishOperation(uuid, generation, operation);
                    if (Bukkit.getPlayer(uuid) == null) {
                        return;
                    }
                    inventoryPrivacyService.hide(player);
                    if (failure.locked()) {
                        messages().send(player, MessageKey.LOGIN_LOCKED,
                                "seconds", secondsCeil(failure.remainingMillis()));
                        scheduleUnlock(uuid, generation, failure.remainingMillis());
                    } else {
                        int remainingAttempts = Math.max(0, failure.maxFailures() - failure.failures());
                        messages().send(player, MessageKey.LOGIN_PASSWORD_WRONG,
                                "attempts", remainingAttempts);
                    }
                });
                return;
            }

            PlayerAccount current = account;
            Instant now = Instant.now();
            String storedIp = configManager.config().ipLogin().recordLastIp() ? ip : null;
            try {
                if (passwordHasher.needsRehash(current.passwordHash())) {
                    String upgraded = passwordHasher.hash(password);
                    accountRepository.updatePassword(uuid, upgraded, current.mustChangePassword());
                    current = current.withPassword(upgraded, current.mustChangePassword());
                    accountCache.put(uuid, current);
                }
                accountRepository.updateLogin(uuid, account.name(), now, storedIp);
                current = current.withLogin(account.name(), now, storedIp, current.loginCount() + 1);
                accountCache.put(uuid, current);
            } catch (StorageException e) {
                logger.warning("登录成功但更新统计/哈希参数失败，不影响本次登录：" + e.getMessage());
            }
            sessionService.createBlocking(uuid, ip);
            failureGuard.recordSuccess(uuid);
            final PlayerAccount finalAccount = current;
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                if (!authStates.setState(uuid, generation, AuthState.AUTHENTICATED)) {
                    authStates.finishOperation(uuid, generation, operation);
                    return;
                }
                authStates.finishOperation(uuid, generation, operation);
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    activateEffects(online, authStates.current(uuid).orElse(null),
                            finalAccount, MessageKey.LOGIN_SUCCESS);
                }
            });
        } catch (RuntimeException e) {
            logger.log(Level.SEVERE, "登录验证发生未预期异常：" + account.name() + "，" + e.getMessage(),
                    debugEnabled() ? e : null);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                authStates.setState(uuid, generation, AuthState.AUTHENTICATING, AuthState.UNAUTHENTICATED);
                authStates.finishOperation(uuid, generation, operation);
                if (Bukkit.getPlayer(uuid) != null) {
                    messages().send(player, MessageKey.STORAGE_ERROR);
                }
            });
        }
    }

    public void logout(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerSession session = authStates.current(uuid).orElse(null);
        if (session == null) {
            messages().send(player, MessageKey.NOT_READY);
            return;
        }
        AuthState state = session.state();
        if (state != AuthState.AUTHENTICATED) {
            messages().send(player, MessageKey.LOGOUT_NOT_LOGGED);
            return;
        }
        if (!configManager.config().auth().allowLogout()) {
            messages().send(player, MessageKey.LOGOUT_DISABLED);
            return;
        }
        long generation = session.generation();
        if (!authStates.setState(uuid, generation, AuthState.AUTHENTICATED, AuthState.UNAUTHENTICATED)) {
            messages().send(player, MessageKey.LOGOUT_NOT_LOGGED);
            return;
        }
        cancelTasks(session);
        if (configManager.config().session().logoutClearsSession()) {
            sessionService.revokeAllAsync(uuid);
        }
        PlayerLocation location = toLocation(player.getLocation());
        PlayerAccount cached = accountCache.get(uuid).orElse(null);
        if (cached != null) {
            PlayerAccount updated = cached.withLocation(location);
            accountCache.put(uuid, updated);
            async.execute(uuid, () -> {
                try {
                    accountRepository.updateLocation(uuid, location);
                } catch (StorageException e) {
                    logger.warning("注销时保存玩家位置失败：" + e.getMessage());
                }
            });
        }
        prepareProtected(player, session);
        scheduleProtectionTasks(player, session);
        inventoryPrivacyService.hide(player);
        messages().send(player, MessageKey.LOGOUT_SUCCESS);
    }

    public void changePassword(Player player, String oldPassword, String newPassword,
                               String confirmNewPassword) {
        UUID uuid = player.getUniqueId();
        PlayerSession session = authStates.current(uuid).orElse(null);
        if (session == null) {
            messages().send(player, MessageKey.NOT_READY);
            return;
        }
        if (session.state() != AuthState.AUTHENTICATED) {
            messages().send(player, MessageKey.CHANGE_PASSWORD_NOT_LOGGED);
            return;
        }
        if (!newPassword.equals(confirmNewPassword)) {
            messages().send(player, MessageKey.CHANGE_PASSWORD_MISMATCH);
            return;
        }
        if (newPassword.equals(oldPassword)) {
            messages().send(player, MessageKey.CHANGE_PASSWORD_SAME_AS_OLD);
            return;
        }
        PasswordPolicy.Result validation = configManager.passwordPolicy().validate(newPassword);
        if (!validation.valid()) {
            sendPolicyFailure(player, validation);
            return;
        }
        PlayerAccount account = accountCache.get(uuid).orElse(null);
        if (account == null) {
            messages().send(player, MessageKey.LOGIN_ACCOUNT_UNAVAILABLE);
            return;
        }
        long generation = session.generation();
        int operation = authStates.beginOperation(uuid, generation, AuthState.AUTHENTICATED);
        if (operation < 0) {
            messages().send(player, MessageKey.CHANGE_PASSWORD_PROCESSING);
            return;
        }
        async.execute(uuid, () -> changePasswordAsync(player, uuid, generation, operation,
                account, oldPassword, newPassword));
    }

    private void changePasswordAsync(Player player, UUID uuid, long generation, int operation,
                                     PlayerAccount account, String oldPassword, String newPassword) {
        if (!authStates.isOperationValid(uuid, generation, operation)) {
            return;
        }
        try {
            if (!passwordHasher.verify(oldPassword, account.passwordHash())) {
                sync(() -> {
                    if (!authStates.isOperationValid(uuid, generation, operation)) {
                        return;
                    }
                    authStates.finishOperation(uuid, generation, operation);
                    if (Bukkit.getPlayer(uuid) != null) {
                        messages().send(player, MessageKey.CHANGE_PASSWORD_OLD_WRONG);
                    }
                });
                return;
            }
            if (!authStates.isOperationValid(uuid, generation, operation)) {
                return;
            }
            PlayerAccount current = account;
            if (passwordHasher.needsRehash(current.passwordHash())) {
                String upgraded = passwordHasher.hash(oldPassword);
                accountRepository.updatePassword(uuid, upgraded, current.mustChangePassword());
                current = current.withPassword(upgraded, current.mustChangePassword());
                accountCache.put(uuid, current);
            }
            String newHash = passwordHasher.hash(newPassword);
            accountRepository.updatePassword(uuid, newHash, false);
            PlayerAccount updated = current.withPassword(newHash, false);
            accountCache.put(uuid, updated);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                authStates.finishOperation(uuid, generation, operation);
                if (Bukkit.getPlayer(uuid) != null) {
                    messages().send(player, MessageKey.CHANGE_PASSWORD_SUCCESS);
                }
            });
        } catch (StorageException e) {
            logStorageError("修改密码写入失败：" + account.name(), e);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                authStates.finishOperation(uuid, generation, operation);
                if (Bukkit.getPlayer(uuid) != null) {
                    messages().send(player, MessageKey.STORAGE_ERROR);
                }
            });
        } catch (RuntimeException e) {
            logger.log(Level.SEVERE, "修改密码发生未预期异常：" + account.name() + "，" + e.getMessage(),
                    debugEnabled() ? e : null);
            sync(() -> {
                if (!authStates.isOperationValid(uuid, generation, operation)) {
                    return;
                }
                authStates.finishOperation(uuid, generation, operation);
                if (Bukkit.getPlayer(uuid) != null) {
                    messages().send(player, MessageKey.STORAGE_ERROR);
                }
            });
        }
    }

    // ------------------------------------------------------------------
    // 管理员业务
    // ------------------------------------------------------------------

    public void adminStatus(CommandSender sender, Player target) {
        UUID uuid = target.getUniqueId();
        AuthState state = authStates.state(uuid);
        int failures = failureGuard.failures(uuid);
        long remaining = secondsCeil(failureGuard.inspect(uuid, configManager.config().failure()).remainingMillis());
        boolean registered = accountCache.get(uuid).isPresent()
                || accountRepositoryExistsForOnline(uuid);
        String stateText = state == null ? "离线" : describeState(state);
        if (sender instanceof Player self && self.getUniqueId().equals(uuid)) {
            messages().send(sender, MessageKey.ADMIN_STATUS_SELF,
                    "state", stateText, "failures", failures, "remaining", remaining);
        } else {
            String registeredText = messages().formatRaw(registered
                    ? MessageKey.ADMIN_STATUS_REGISTERED : MessageKey.ADMIN_STATUS_UNREGISTERED);
            messages().send(sender, MessageKey.ADMIN_STATUS_OTHER,
                    "player", target.getName(), "state", stateText, "failures", failures,
                    "remaining", remaining, "registered", registeredText);
        }
    }

    private boolean accountRepositoryExistsForOnline(UUID uuid) {
        // 在线玩家首次加入时账号状态已是 UNAUTHENTICATED/RESTRICTED/AUTHENTICATED 则说明已注册
        AuthState state = authStates.state(uuid);
        return state == AuthState.UNAUTHENTICATED || state == AuthState.RESTRICTED
                || state == AuthState.AUTHENTICATED || state == AuthState.AUTHENTICATING;
    }

    public void adminPlayerInfo(CommandSender sender, String targetName) {
        async.executeGlobal(() -> {
            try {
                Optional<PlayerAccount> found = accountRepository.findByName(targetName);
                if (found.isEmpty()) {
                    sync(() -> messages().send(sender, MessageKey.ADMIN_PLAYER_NOT_FOUND,
                            "player", targetName));
                    return;
                }
                PlayerAccount account = found.get();
                AuthState state = authStates.state(account.uuid());
                String stateText = state == null ? "离线" : describeState(state);
                String registeredAt = formatTime(account.registeredAt());
                String lastLogin = account.lastLoginAt() == null ? "-" : formatTime(account.lastLoginAt());
                String lastIp = account.lastIp() == null || account.lastIp().isBlank() ? "-" : account.lastIp();
                String lastLocation = account.lastLocation() == null ? "-"
                        : account.lastLocation().world() + " (" + formatCoord(account.lastLocation().x())
                        + ", " + formatCoord(account.lastLocation().y()) + ", "
                        + formatCoord(account.lastLocation().z()) + ")";
                String mustChange = account.mustChangePassword() ? "是" : "否";
                sync(() -> messages().send(sender, MessageKey.ADMIN_PLAYER_INFO,
                        "player", account.name(), "uuid", account.uuid().toString(),
                        "state", stateText, "registered_at", registeredAt,
                        "last_login", lastLogin, "last_ip", lastIp,
                        "login_count", account.loginCount(), "must_change", mustChange,
                        "last_location", lastLocation));
            } catch (StorageException e) {
                logStorageError("管理员查询玩家账号失败：" + targetName, e);
                sync(() -> messages().send(sender, MessageKey.STORAGE_ERROR));
            }
        });
    }

    public void adminUnregister(CommandSender sender, String targetName) {
        async.executeGlobal(() -> {
            try {
                Optional<PlayerAccount> found = accountRepository.findByName(targetName);
                if (found.isEmpty()) {
                    sync(() -> messages().send(sender, MessageKey.ADMIN_PLAYER_NOT_FOUND,
                            "player", targetName));
                    return;
                }
                PlayerAccount account = found.get();
                async.execute(account.uuid(), () -> {
                    try {
                        authStates.current(account.uuid()).ifPresent(session ->
                                authStates.cancelOperations(account.uuid(), session.generation()));
                        accountRepository.delete(account.uuid());
                        sessionService.revokeAllBlocking(account.uuid());
                        failureGuard.reset(account.uuid());
                        accountCache.remove(account.uuid());
                        sync(() -> {
                            Player online = Bukkit.getPlayer(account.uuid());
                            if (online != null) {
                                PlayerSession session = authStates.current(account.uuid()).orElse(null);
                                if (session != null) {
                                    cancelTasks(session);
                                    authStates.cancelOperations(account.uuid(), session.generation());
                                    authStates.setState(account.uuid(), session.generation(),
                                            AuthState.UNREGISTERED);
                                    prepareProtected(online, session);
                                    scheduleProtectionTasks(online, session);
                                }
                                captchaService.release(online);
                                inventoryPrivacyService.reveal(online);
                                messages().send(online, MessageKey.ADMIN_UNREGISTER_NOTIFY);
                                if (configManager.config().captcha().enabled()) {
                                    captchaService.issue(online);
                                    messages().send(online, MessageKey.REGISTER_PROMPT_CAPTCHA);
                                } else {
                                    messages().send(online, MessageKey.REGISTER_PROMPT);
                                }
                            }
                            messages().send(sender, MessageKey.ADMIN_UNREGISTER_SUCCESS,
                                    "player", account.name());
                            audit.log(sender.getName(), "unregister", account.name());
                        });
                    } catch (StorageException e) {
                        logStorageError("管理员注销账号失败：" + account.name(), e);
                        sync(() -> messages().send(sender, MessageKey.STORAGE_ERROR));
                    }
                });
            } catch (StorageException e) {
                logStorageError("管理员注销查询账号失败：" + targetName, e);
                sync(() -> messages().send(sender, MessageKey.STORAGE_ERROR));
            }
        });
    }

    public void adminResetPassword(CommandSender sender, String targetName) {
        async.executeGlobal(() -> {
            try {
                Optional<PlayerAccount> found = accountRepository.findByName(targetName);
                if (found.isEmpty()) {
                    sync(() -> messages().send(sender, MessageKey.ADMIN_PLAYER_NOT_FOUND,
                            "player", targetName));
                    return;
                }
                PlayerAccount account = found.get();
                String temporaryPassword = RandomPasswords.generate(configManager.passwordPolicy());
                async.execute(account.uuid(), () -> {
                    try {
                        String hash = passwordHasher.hash(temporaryPassword);
                        accountRepository.updatePassword(account.uuid(), hash, true);
                        sessionService.revokeAllBlocking(account.uuid());
                        failureGuard.reset(account.uuid());
                        authStates.current(account.uuid()).ifPresent(session ->
                                authStates.cancelOperations(account.uuid(), session.generation()));
                        accountCache.get(account.uuid()).ifPresent(cached ->
                                accountCache.put(account.uuid(), cached.withPassword(hash, true)));
                        sync(() -> {
                            Player online = Bukkit.getPlayer(account.uuid());
                            if (online != null) {
                                PlayerSession session = authStates.current(account.uuid()).orElse(null);
                                if (session != null) {
                                    cancelTasks(session);
                                    authStates.cancelOperations(account.uuid(), session.generation());
                                    authStates.setState(account.uuid(), session.generation(),
                                            AuthState.UNAUTHENTICATED);
                                    prepareProtected(online, session);
                                    scheduleProtectionTasks(online, session);
                                }
                                captchaService.release(online);
                                inventoryPrivacyService.hide(online);
                                messages().send(online, MessageKey.ADMIN_RESET_NOTIFY);
                            }
                            messages().send(sender, MessageKey.ADMIN_RESET_SUCCESS,
                                    "player", account.name(), "password", temporaryPassword);
                            audit.log(sender.getName(), "resetpassword", account.name());
                        });
                    } catch (StorageException e) {
                        logStorageError("管理员重置密码失败：" + account.name(), e);
                        sync(() -> messages().send(sender, MessageKey.STORAGE_ERROR));
                    }
                });
            } catch (StorageException e) {
                logStorageError("管理员重置密码查询失败：" + targetName, e);
                sync(() -> messages().send(sender, MessageKey.STORAGE_ERROR));
            }
        });
    }

    // ------------------------------------------------------------------
    // 保护/任务/工具
    // ------------------------------------------------------------------

    private void prepareProtected(Player player, PlayerSession session) {
        AppConfig.Protection protection = configManager.config().protection();
        session.intendedLocation(toLocation(player.getLocation()));
        if (protection.teleportToSpawn()) {
            Location spawn = spawnLocation();
            if (spawn != null) {
                player.teleport(spawn);
            }
        }
        if (protection.invulnerable()) {
            player.setInvulnerable(true);
        }
    }

    private void activateEffects(Player player, PlayerSession session, PlayerAccount account,
                                 MessageKey successKey) {
        if (session != null) {
            cancelTasks(session);
        }
        inventoryPrivacyService.reveal(player);
        captchaService.restoreAfterVerification(player);
        player.setInvulnerable(false);
        AppConfig.Protection protection = configManager.config().protection();
        if (protection.teleportToSpawn() && protection.restoreLastLocation()) {
            PlayerLocation target = account == null ? null : account.lastLocation();
            if (target == null && session != null) {
                target = session.intendedLocation();
            }
            Location destination = toBukkit(target);
            if (destination != null) {
                player.teleport(destination);
            }
        }
        if (successKey != null) {
            messages().send(player, successKey, "player", player.getName());
        }
        if (account != null && account.mustChangePassword()) {
            messages().send(player, MessageKey.LOGIN_MUST_CHANGE);
        }
    }

    private void scheduleProtectionTasks(Player player, PlayerSession session) {
        cancelTasks(session);
        int timeoutSeconds = configManager.config().auth().loginTimeoutSeconds();
        long timeoutTicks = timeoutSeconds * 20L;
        BukkitTask timeoutTask = Bukkit.getScheduler().runTaskLater(plugin,
                () -> handleTimeout(player.getUniqueId(), session.generation()), timeoutTicks);
        session.timeoutTaskId(timeoutTask.getTaskId());
        AppConfig.Protection protection = configManager.config().protection();
        if (protection.reminderEnabled()) {
            long intervalTicks = protection.reminderIntervalSeconds() * 20L;
            BukkitTask reminderTask = Bukkit.getScheduler().runTaskTimer(plugin,
                    () -> sendReminder(player.getUniqueId(), session.generation(), timeoutSeconds),
                    intervalTicks, intervalTicks);
            session.reminderTaskId(reminderTask.getTaskId());
        }
    }

    private void cancelTasks(PlayerSession session) {
        if (session.timeoutTaskId() != -1) {
            Bukkit.getScheduler().cancelTask(session.timeoutTaskId());
            session.timeoutTaskId(-1);
        }
        if (session.reminderTaskId() != -1) {
            Bukkit.getScheduler().cancelTask(session.reminderTaskId());
            session.reminderTaskId(-1);
        }
    }

    private void handleTimeout(UUID uuid, long generation) {
        if (!authStates.isCurrent(uuid, generation) || authStates.isAuthenticated(uuid)) {
            return;
        }
        Player player = Bukkit.getPlayer(uuid);
        if (player == null) {
            return;
        }
        player.kickPlayer(messages().format(MessageKey.PROTECTION_TIMEOUT_KICK));
        logger.info("玩家 " + player.getName() + " 登录超时，已移出服务器。");
    }

    private void scheduleUnlock(UUID uuid, long generation, long remainingMillis) {
        long delayTicks = Math.max(1L, (remainingMillis + 49L) / 50L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!authStates.isCurrent(uuid, generation)) {
                return;
            }
            if (authStates.setState(uuid, generation, AuthState.RESTRICTED, AuthState.UNAUTHENTICATED)) {
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    messages().send(online, MessageKey.LOGIN_LOCKED_LIFTED);
                }
            }
        }, delayTicks);
    }

    private void sendReminder(UUID uuid, long generation, int timeoutSeconds) {
        if (!authStates.isCurrent(uuid, generation) || authStates.isAuthenticated(uuid)) {
            return;
        }
        Player player = Bukkit.getPlayer(uuid);
        PlayerSession session = authStates.current(uuid).orElse(null);
        if (player == null || session == null) {
            return;
        }
        long elapsed = Duration.between(session.joinedAt(), Instant.now()).getSeconds();
        long remaining = Math.max(0, timeoutSeconds - elapsed);
        if (remaining > 0) {
            messages().send(player, MessageKey.PROTECTION_REMINDER, "seconds", remaining);
        }
    }

    private void sendPolicyFailure(Player player, PasswordPolicy.Result result) {
        MessageKey key = switch (result.reason()) {
            case TOO_SHORT -> MessageKey.PASSWORD_TOO_SHORT;
            case TOO_LONG -> MessageKey.PASSWORD_TOO_LONG;
            case MISSING_DIGIT -> MessageKey.PASSWORD_MISSING_DIGIT;
            case MISSING_LETTER -> MessageKey.PASSWORD_MISSING_LETTER;
            case MISSING_UPPERCASE -> MessageKey.PASSWORD_MISSING_UPPERCASE;
            case MISSING_LOWERCASE -> MessageKey.PASSWORD_MISSING_LOWERCASE;
            case MISSING_SPECIAL -> MessageKey.PASSWORD_MISSING_SPECIAL;
            case REPEATED_CHARS -> MessageKey.PASSWORD_REPEATED_CHARS;
            case SEQUENTIAL -> MessageKey.PASSWORD_SEQUENTIAL;
            case BANNED -> MessageKey.PASSWORD_BANNED;
            case OK -> null;
        };
        if (key != null) {
            messages().send(player, key, "min", result.minLength(), "max", result.maxLength(),
                    "length", result.sequentialLength());
        }
    }

    private void sync(Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        Runnable guarded = () -> {
            if (!plugin.isEnabled()) {
                return;
            }
            try {
                task.run();
            } catch (RuntimeException e) {
                logger.log(Level.SEVERE, "同步回调执行失败：" + e.getMessage(), e);
            }
        };
        if (Bukkit.isPrimaryThread()) {
            guarded.run();
        } else {
            try {
                Bukkit.getScheduler().runTask(plugin, guarded);
            } catch (RuntimeException ignored) {
                // 插件已进入关闭流程
            }
        }
    }

    private Messages messages() {
        return configManager.messages();
    }

    private boolean debugEnabled() {
        return configManager.config().logging().debug();
    }

    private void logStorageError(String context, StorageException e) {
        logger.log(Level.SEVERE, context + "：" + e.getMessage(), debugEnabled() ? e : null);
    }

    private static String ipOf(Player player) {
        InetSocketAddress address = player.getAddress();
        if (address == null) {
            return "unknown";
        }
        String host = address.getHostString();
        return host == null || host.isBlank() ? "unknown" : host;
    }

    private static long secondsCeil(long millis) {
        return Math.max(0, (millis + 999) / 1000);
    }

    private static Location spawnLocation() {
        if (Bukkit.getWorlds().isEmpty()) {
            return null;
        }
        World world = Bukkit.getWorlds().get(0);
        return world.getSpawnLocation().clone();
    }

    private static PlayerLocation toLocation(Location location) {
        if (location == null || location.getWorld() == null) {
            return null;
        }
        return new PlayerLocation(location.getWorld().getName(), location.getX(), location.getY(),
                location.getZ(), location.getYaw(), location.getPitch());
    }

    private static Location toBukkit(PlayerLocation location) {
        if (location == null) {
            return null;
        }
        World world = Bukkit.getWorld(location.world());
        if (world == null) {
            return null;
        }
        return new Location(world, location.x(), location.y(), location.z(),
                location.yaw(), location.pitch());
    }

    private static String formatTime(Instant instant) {
        return instant == null ? "-" : ADMIN_TIME.format(instant);
    }

    private static String formatCoord(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    private static String describeState(AuthState state) {
        return switch (state) {
            case UNREGISTERED -> "未注册";
            case UNAUTHENTICATED -> "未登录";
            case AUTHENTICATING -> "正在验证";
            case AUTHENTICATED -> "已登录";
            case RESTRICTED -> "登录受限";
        };
    }
}
