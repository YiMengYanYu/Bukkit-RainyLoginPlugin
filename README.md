# RainyLogin

RainyLogin 是一款面向 Minecraft Java 版服务器的轻量、独立、安全的账号登录插件，支持 Bukkit / Spigot / Paper / Purpur，最低目标版本为 Minecraft 1.20.1。

2.0.0 是一次完整重构：彻底移除了所有非登录模块、通信代码与历史第三方依赖，登录核心改为围绕 UUID、异步存储、强密码哈希与安全默认值重新设计。项目继续保持单一插件、少依赖、易配置的定位。

> 设计思路参考了成熟开源登录插件的常见实践：例如 AuthMeReloaded 的密码哈希升级/会话/旧数据迁移思路，LibreLogin 的认证状态与安全默认值，以及 xAuth 的轻量独立定位。实现代码全部为本项目重新编写。

## 核心功能

- **注册**：`/register <密码> <确认密码> <验证码>`（首次注册），校验一致性、密码策略、地图验证码与重复注册，成功后自动登录。
- **地图验证码防假人（默认开启）**：未注册玩家进入时，客户端主手会显示一张写着 5 位验证码的地图；地图只通过虚拟装备包发送到客户端，不写入/不替换背包、不消耗原有物品；验证码默认 60 秒过期、可输错 3 次、600ms 提交冷却，过期或次数耗尽自动刷新地图。
- **登录前背包隐私（默认开启）**：已注册但未登录的玩家，客户端背包、快捷栏、护甲与副手均显示为空；只发送客户端空背包/空装备数据，服务端真实背包、装备与存档完全不变，登录成功后重新同步真实数据，断电也不会丢物品。
- **登录**：`/login <密码>`，PBKDF2-HMAC-SHA256 验证；失败不改变未登录状态。
- **注销**：`/logout`，清除会话并重新进入保护状态，可配置开关。
- **修改密码**：`/changepassword <旧密码> <新密码> <确认新密码>`，不展示或读取原始密码。
- **统一认证状态机**：`未注册 / 未登录 / 正在验证 / 已登录 / 登录受限`，未知状态按未登录处理（fail-closed），全部以 UUID 为键。
- **未登录保护**：移动、跳跃、破坏/放置方块、打开容器、点击背包、合成、使用物品、丢弃/拾取物品、攻击、受伤、与实体交互、聊天、非白名单命令，每一项都可以单独关闭。
- **事件驱动保护**：移动保护直接在 `PlayerMoveEvent` 中处理，不使用高频轮询任务；超时踢出与登录提醒每个未登录玩家仅一个延迟/重复任务，登录或退出即取消。
- **命令白名单**：自动展开命令别名，统一处理大小写、首尾/多余空白与 `插件:命令` 命名空间，避免简单字符串包含判断被绕过；支持权限节点例外。
- **强密码存储**：PBKDF2-HMAC-SHA256，每个密码独立 16 字节安全随机盐，256 位输出，默认 600,000 次迭代；格式自带迭代次数，登录时可按新配置自动重新哈希。
- **密码策略**：长度、数字、字母、大小写、特殊字符、连续重复、简单连续密码（如 `1234`、`abcd`）、自定义禁用密码列表全部可配置。
- **登录失败保护**：提交冷却、失败冷却、连续失败计数、自动过期、达到阈值后的临时限制（默认不永久封禁）。
- **会话登录（默认关闭）**：并非按 IP 判断，而是“服务端内存中的 256 位随机会话令牌 + UUID + 有效期 + 可选 IP 绑定”；内存保存令牌原文、数据库只保存 SHA-256 摘要；每次恢复轮换令牌并滑动续期，可限制并发会话、注销清除；服务器重启后内存令牌清空，不会仅凭 UUID 自动信任。
- **IP 自动登录（可选、默认关闭）**：同 IP 且允许时可免密进入；可限制同 IP 多账号、IP 变化重新验证、最近 IP 记录。
- **独立账号白名单**：数据库持久化，登录时只读内存缓存，与认证逻辑解耦。
- **异步数据库**：默认 SQLite，可选 MySQL/MariaDB；按 UUID 分片串行执行哈希/数据库任务，同一玩家顺序一致、不同玩家并行，主线程不执行耗时数据库查询。
- **旧数据自动迁移**：识别 `player_passwords.yml`、`whitelist.yml`，并附带迁移 `offline-locations.yml`；迁移前备份，明文密码安全哈希，迁移后校验数量与完整性，失败保留原始文件。
- **SQLite 自动/手动备份**：`VACUUM INTO` 一致性快照，异步执行、自动清理旧备份、支持关闭前备份与管理命令手动备份。
- **中文配置与消息**：4 个配置文件全部带中文注释；所有玩家可见消息集中在 `messages.yml`，支持 `&` 颜色代码、前缀与占位符。
- **统一管理命令与权限**：`/rainylogin` 提供帮助、重载、状态、账号查询、注销、重置密码、白名单、备份；敏感操作写入审计日志。

## 支持版本与服务端

| 项目 | 支持/验证情况 |
|---|---|
| Minecraft | 最低 1.20.1；目标 1.20.1 及以上 |
| API 编译 | Spigot API 1.20.1（默认构建）、Spigot API 1.21.1、Paper API 1.21.4 编译通过 |
| 实机冒烟 | Paper 从 1.20.1 到 26.4 的全部 21 个官方正式版本通过插件加载、命令、备份、旧数据迁移、关闭测试；其中 18 个版本（1.20.1–26.1.2）额外使用 headless 协议客户端实测空背包隐藏/登录后恢复且无异常日志 |
| 服务端 | Bukkit、Spigot、Paper、Purpur；核心使用稳定 Bukkit API；登录前空背包通过反射发送服务端自带数据包类实现，无编译期 NMS 依赖、无第三方插件依赖 |
| 插件运行环境 | Java 17 及以上（Minecraft 1.20.1 使用 Java 17；较新版本服务端按其要求使用 Java 21+） |
| 构建与测试环境 | Gradle 8.14.3；JDK 17 或 21（测试依赖 MockBukkit 3.88.1 需要 Java 17+，本项目已在 JDK 17 与 JDK 21 上验证） |

说明：

- 当前环境完成了 Paper 官方正式版 1.20.1、1.20.2、1.20.4、1.20.5、1.20.6、1.21、1.21.1、1.21.3、1.21.4、1.21.5、1.21.6、1.21.7、1.21.8、1.21.9、1.21.10、1.21.11、26.1.1、26.1.2、26.2、26.3、26.4 的逐版本真实服务端冒烟（共 21 个版本）。其中前 18 个版本用 headless 协议客户端完成“发放真实物品 → 退出 → 重进未登录客户端背包为空 → 登录后物品恢复 → 无 RainyLogin 警告”的完整验证；26.2/26.3/26.4 因上游 mineflayer/minecraft-data 尚未提供对应协议数据，额外完成真实服务端启动冒烟与 NMS 映射/空槽 AIR 同步探针验证。
- Spigot 通过官方 API 编译验证；Purpur 与 Paper 共用 Bukkit 子集与映射机制，但本次环境访问 Purpur 下载源过慢，未完成 Purpur 实机启动验证。正式上线前建议按下方“多版本验证”在目标服务端再执行一次冒烟脚本。
- 插件 JAR 使用 `--release 17` 编译，1.20.1 服务端可直接运行；本仓库的单元/集成测试由 MockBukkit 3.88.1 驱动，测试 JVM 可使用 Java 17 或 21。

## 安装方法

1. 构建得到 `RainyLogin/build/libs/RainyLogin-2.0.0.jar`（或使用已构建产物）。
2. 将 JAR 放入服务端的 `plugins/` 目录。
3. 启动一次服务器，插件会在 `plugins/RainyLogin/` 自动生成：
   ```text
   plugins/RainyLogin/
   ├── config.yml
   ├── messages.yml
   ├── database.yml
   ├── password-policy.yml
   ├── playerdata/          # SQLite 默认数据文件所在目录
   ├── backups/             # 自动/手动备份与旧数据迁移备份
   └── logs/audit.log       # 管理员敏感操作审计日志
   ```
4. 按需修改配置；热配置可用 `/rainylogin reload` 或 `/rl reload`，`database.yml` 变更需重启服务器。
5. 首次启动时若存在旧版数据文件，会在后台自动迁移，详见“旧版本数据迁移”。

> 不需要安装 LuckPerms、Vault、PlaceholderAPI 等任何前置插件。插件不注册 PlaceholderAPI 变量，也不依赖 Vault 经济系统。

## 命令说明

### 玩家命令

| 命令 | 别名 | 说明 | 权限 |
|---|---|---|---|
| `/register <密码> <确认密码> <验证码>` | `/reg` | 首次注册并自动登录；关闭验证码后可用两参数形式 | `rainylogin.register`（默认所有人） |
| `/login <密码>` | `/l` | 登录 | `rainylogin.login`（默认所有人） |
| `/logout` | 无 | 主动注销并回到保护状态 | `rainylogin.logout`（默认所有人） |
| `/changepassword <旧密码> <新密码> <确认新密码>` | `/changepw` | 修改密码 | `rainylogin.changepassword`（默认所有人） |

说明：命令参数以空格分隔，密码与验证码中不能包含空格；验证码不区分大小写。`captcha.enabled: true`（默认）时首次注册必须提供第三参数验证码；将其设为 `false` 后恢复 `/register <密码> <确认密码>` 两参数用法。注册/登录/改密参数数量不正确时会返回中文用法。

### 管理员命令

统一入口 `/rainylogin`（别名 `/rl`），控制台可执行不涉及临时密码的子命令：

| 命令 | 说明 | 权限节点 |
|---|---|---|
| `/rainylogin help` | 查看帮助 | `rainylogin.admin`（或任意管理子权限） |
| `/rainylogin reload` | 重载 `config.yml`、`messages.yml`、`password-policy.yml` | `rainylogin.admin.reload` |
| `/rainylogin info` | 查看版本、就绪状态、存储类型、活跃会话数、白名单数量 | `rainylogin.admin.info` |
| `/rainylogin status [玩家]` | 查看在线玩家认证状态、失败次数、剩余限制秒数 | `rainylogin.admin.status` |
| `/rainylogin player <玩家>` | 查询账号详情（UUID、注册/登录时间、最近 IP、登录次数、上次位置等） | `rainylogin.admin.player` |
| `/rainylogin unregister <玩家>` | 注销账号、清除会话与失败计数；在线玩家会回到未注册保护 | `rainylogin.admin.unregister` |
| `/rainylogin resetpassword <玩家>` | 重置为随机临时密码并标记下次登录需改密；**仅游戏内管理员可执行**，避免临时密码进入控制台日志 | `rainylogin.admin.resetpassword` |
| `/rainylogin whitelist add <玩家>` | 加入账号白名单 | `rainylogin.admin.whitelist` |
| `/rainylogin whitelist remove <玩家>` | 移出账号白名单 | `rainylogin.admin.whitelist` |
| `/rainylogin whitelist list` | 查看白名单（名称、添加人、添加时间） | `rainylogin.admin.whitelist` |
| `/rainylogin backup` | 立即创建一次 SQLite 备份（异步） | `rainylogin.admin.backup` |

权限补充：

- `rainylogin.*` 为全部权限聚合节点，默认仅 OP。
- `rainylogin.protection.command-bypass`：未登录时绕过命令白名单，默认 OP；可在 `config.yml` 中修改 `protection.command-bypass-permission` 或留空关闭该例外。
- `rainylogin.admin` 的子权限在 `plugin.yml` 中声明，可整体授予管理员，也可只授予某个子节点（命令执行器会逐项检查）。
- 不带玩家参数的 `/rainylogin status` 只能由玩家执行；控制台需显式指定在线玩家。
- 审计日志记录操作者、动作、目标，不记录临时密码、真实密码或哈希。

## 配置文件说明

所有默认配置与注释均为简体中文；缺失文件会自动生成，缺失字段使用内置默认值，不需要手动补全。

### config.yml

- `auth`：注册开关、注销开关、登录超时（默认 60 秒）、是否隐藏加入广播。
- `protection`：14 项独立保护开关、命令白名单及权限例外、出生点传送、登录后恢复上次位置、未登录无敌、提醒间隔。
- `captcha`：首次注册地图验证码开关（默认开启）、验证码长度（4-7，默认 5）、有效期（默认 60 秒）、最大错误次数（默认 3）、提交冷却（默认 600ms）。
- `privacy.hide-inventory-until-login`：已注册未登录玩家是否在客户端显示空背包（默认开启）。只发送客户端数据包，不修改服务端背包。
- `session`：会话自动登录开关（**默认关闭**）、有效期（开启后默认 30 分钟）、IP 绑定、并发会话、注销清除、清理间隔。
- `ip-login`：IP 自动登录（默认关闭）、多账号、IP 变化重验、最近 IP 记录。
- `whitelist.enabled`：独立白名单总开关（默认关闭）。
- `failure`：最大连续失败次数、提交冷却、失败冷却、临时限制时长、失败计数过期时间。
- `security`：PBKDF2 迭代次数、玩家名称正则校验。
- `logging`：调试模式、审计文件开关。
- `backup`：自动备份开关、间隔、最大保留数、关闭前备份、保存目录。
- `performance.async-threads`：异步分片线程数（默认 2）。

### messages.yml

`prefix` 为全局前缀；其余按 `error / command / login / register / logout / changepassword / password / protection / captcha / whitelist / admin` 分组。支持 `&` 颜色代码与常用占位符，例如 `{player}`、`{seconds}`、`{attempts}`、`{min}`、`{max}`、`{length}`、`{count}`、`{error}`、`{file}`。

### database.yml

- `type: sqlite`（默认）或 `mysql` / `mariadb`。
- `sqlite.file` 默认 `playerdata/rainylogin.db`。
- MySQL 支持 `mysql.password: "${ENV_NAME:-fallback}"` 从环境变量读取密码，避免把真实密码写入配置文件；密码不会出现在插件普通日志或 `DatabaseConfig#toString()` 中。
- `connection-timeout-millis`、`table-prefix`（仅字母数字下划线，最长 12 位）。
- SQLite 连接池固定为 1（单写者 + WAL），MySQL 连接池默认 8。

### password-policy.yml

默认至少 8 位、最多 64 位，必须同时包含字母和数字，禁止常见弱密码，检测 4 位及以上连续字符；大小写、特殊字符、允许连续重复等均为独立开关。

## 数据存储与安全设计

### 存储

- 数据访问接口：`AccountRepository`、`SessionRepository`、`WhitelistRepository`。
- 默认 SQLite 文件：`plugins/RainyLogin/playerdata/rainylogin.db`。
- 表：`{table-prefix}accounts`、`{table-prefix}sessions`、`{table-prefix}whitelist`。
- 账号表保存 UUID、名称、名称小写索引、密码哈希、注册时间、最近登录时间、最近 IP、登录次数、下次需改密标记、上次退出位置。
- 会话表只保存会话 ID、UUID、令牌 SHA-256 摘要、IP、创建/过期时间。
- 所有 SQL 使用 `PreparedStatement` 参数绑定；连接池有上限、获取超时、借出校验、归还回滚/重置、关闭释放。
- 每个玩家的哈希、数据库、会话任务按 UUID 分片到同一单线程队列，避免同一玩家并发读改写；不同玩家可并行。
- 账号缓存仅保留在线玩家，退出后异步移除；失败计数与过期会话由维护任务清理，避免无限增长。
- 插件关闭时按顺序：保存在线已登录玩家位置 -> 等待异步任务完成 -> 关闭前备份 -> 关闭连接池。

### 密码与会话

- 密码格式：`pbkdf2_sha256$迭代次数$盐(Base64URL)$派生密钥(Base64URL)`。
- 验证使用常量时间比较；哈希/验证会清理 `PBEKeySpec` 与字符数组。
- 不记录明文密码、完整哈希、数据库密码；不提供查看原始密码的命令。
- 管理员重置生成临时密码并标记 `must_change_password`，撤销会话与失败计数，仅通过游戏内消息返回给执行管理员。
- 会话内存快照为权威，数据库镜像仅存摘要；每次恢复校验摘要、有效期、IP（若开启），并轮换令牌、滑动续期。服务器重启后内存令牌清空，旧会话自动失效。

### 登录保护与命令白名单

- 默认进入即保护：传送到出生点、给予无敌（可关）、禁止坐标移动；所有保护开关独立读取最新配置。
- 未认证玩家视为未登录（fail-closed）；玩家退出或重连时 generation 递增，旧异步回调无法影响新连接。
- 命令解析：去除首尾/命令前空白、统一小写、去除插件命名空间，再匹配白名单；白名单构建时会展开 Bukkit 命令的规范名与全部别名。
- 不依赖高频轮询：移动/方块/交互/背包/聊天/命令均为事件监听；超时踢出与提醒使用按玩家任务并在登录/退出时取消。

### 地图验证码（防假人/脚本注册）

- 默认流程：未注册玩家加入后，服务端为该 UUID 生成 5 位随机验证码（字符集为去掉 `I/L/O/0/1` 的 `A-Z` 与 `2-9`，共 31 个字符，约 2860 万种组合），并绘制为 128×128 的服务器地图图像。
- **不占背包、不吞物品**：显示时使用 Bukkit `Player#sendEquipmentChange(player, EquipmentSlot.HAND, mapItem)` 只向该玩家客户端发送虚拟主手装备，再用 `Player#sendMap(MapView)` 发送地图内容；服务端真实背包和主手物品完全不变，没有任何“先保存物品再恢复”的回滚流程。
- **玩家不会真正获得地图**：`FILLED_MAP` 物品只作为客户端数据包显示，不进入玩家背包/掉落物/数据库；玩家切换快捷栏时服务端与客户端槽位保持同步，并在下一 tick 把验证码重新发送到新选中槽位。注册完成、验证码校验成功、退出、管理员重置/注销或关服时，只发送真实主手物品同步包并刷新背包显示。
- **验证期间临时锁定物品操作**：为避免客户端拿着虚拟地图却对真实背包/真实主手物品产生误操作，验证码有效期内取消切换副手、丢弃、拾取、交互、使用/消耗物品、倒水/装水、打开/点击背包、合成等；验证成功/失效后自动解除。该锁定独立于 `protection` 开关，即使关闭普通保护，验证码期间也不会出现物品栏不同步或物品损失。
- **防暴力尝试**：默认 60 秒过期、最多输错 3 次、两次提交至少间隔 600ms；过期或错误次数耗尽自动刷新验证码并重新展示地图；验证码与密码登录失败次数相互独立。验证码只保存在内存，不写入日志、数据库或审计文件。
- 地图渲染使用自带的 5×7 点阵字符（不依赖 AWT 字体/其他插件），带背景噪点、干扰线和阴影；同一挑战重复渲染结果一致，不同玩家共享一个内部 `MapView` 但按查看者 UUID 分别绘制各自验证码。
- 整条流程仅使用 Bukkit API（`sendEquipmentChange`、`sendMap`、`MapView`、`MapRenderer`、`MapCanvas`），无 NMS、无 ProtocolLib、无第三方插件依赖；已通过 Spigot API 1.20.1/1.21.1 与 Paper API 1.21.4 编译检查。

### 登录前背包隐私（默认开启）

- 目的：防止已注册账号在未登录时被其他人冒用进入，直接看到该账号背包、快捷栏、护甲或副手中的物品。
- **只发送空背包数据，不修改服务端真实背包**：使用 Bukkit `Player#sendEquipmentChange` 清空客户端装备显示，并构造客户端 `ClientboundContainerSetContentPacket` / `PacketPlayOutWindowItems`（容器 0、46 个槽位、空 carried item）通过反射发送给该玩家；服务端真实 `PlayerInventory`、装备、末影箱、玩家数据文件与数据库均保持原样，不存在“先清空再恢复”的回滚流程，服务器意外断电也不会因为本功能丢物品。
- 空护甲/空副手槽位统一发送 `AIR` 物品栈，而非 `null`：`CraftPlayer#sendEquipmentChange` 的单槽重载内部使用 `Map.of(slot, item)`，部分版本（如 Paper 1.20.1、Paper 26.3）会因 `null` 值抛 NPE。六个装备槽分别同步，即使某个槽位异常也不会中断其余槽位的恢复。
- **兼容两种服务端映射**：Spigot 1.20.1/1.21.x 映射（`EntityPlayer.c` / `PlayerConnection` / `PacketPlayOutWindowItems`）与 Paper 1.20.5+/1.21.x Mojang 映射（`ServerPlayer.connection` / `ServerGamePacketListenerImpl` / `ClientboundContainerSetContentPacket`）均通过反射自动识别；不需要 ProtocolLib、NMS 编译依赖或其他插件。
- **失败时 fail-closed**：如果当前服务端版本/映射导致数据包发送失败，正式 CraftPlayer 环境会记录一次严重日志并断开受影响玩家，而不是回退到显示真实背包；管理员可在 `config.yml` 中设置 `privacy.hide-inventory-until-login: false` 关闭该功能。
- **隐藏期间的交互保护**：客户端只拿到空背包数据，若允许点击空界面，服务端仍可能按真实槽位处理点击。因此隐藏期间会取消背包打开/点击/拖拽/合成、丢弃、拾取、副手切换、交互、使用/消耗物品、倒水/装水等操作，并忽略任何可能的物品同步；这些保护独立于 `protection` 开关，不会出现“看不到物品却误操作真实背包”。
- **生命周期**：已注册玩家加入后立即进入隐藏状态（下一 tick 再发送一次以覆盖原版/其他插件较晚的背包同步）；注销、管理员重置密码后重新隐藏；登录成功、会话/IP 自动登录成功、管理员注销账号（变为未注册）后调用 `updateInventory()` 与真实装备同步恢复客户端显示；退出时清理内存状态；`/rainylogin reload` 关闭该配置会立即恢复所有在线玩家的真实背包显示。
- **与验证码协作**：未注册玩家会先恢复真实（通常为空或新手物资）背包显示，再展示虚拟地图验证码；验证码通过虚拟装备包显示，仍不占用真实背包。两者均由独立服务管理，互不覆盖。
- 已使用 headless Minecraft 协议客户端在 Paper 1.20.1 与 Paper 1.21.4 上实测：已登录会话给 Alice 发放 `diamond_sword` 与 `diamond×5` 并退出（服务端已保存真实背包）；Alice 再次进入但未登录时客户端收到空背包数据、客户端背包为空；输入密码登录后客户端物品恢复为 `diamond_sword` 与 `diamond×5`，服务端真实物品从未被清空。

### 异步与修改保护

- 所有玩家相关耗时操作（PBKDF2、SQLite/MySQL、会话镜像）都在 `AsyncExecutor` 的分片线程中执行。
- 主线程只处理 Bukkit 事件、发送消息、传送玩家与状态 CAS；异步完成后通过调度器回到主线程执行 Bukkit 操作。
- 登录/注册/改密同一玩家同一时刻只允许一个互斥操作；管理员重置/注销会递增操作序列，使旧的异步登录/改密结果失效。
- 管理操作与后台任务失败会记录带上下文的简洁日志；调试模式才输出异常堆栈。

## 旧版本数据迁移

首次启动时若 `plugins/RainyLogin/` 下存在以下旧文件，会自动迁移：

- `player_passwords.yml`：旧格式为 `玩家名称 -> { password: 明文密码, uuid: UUID }`。
- `whitelist.yml`：旧格式为 `whitelist: [玩家名称, ...]`。
- `offline-locations.yml`（兼容迁移）：旧格式为 `offlineLocations: { 玩家名称: "世界:x:y:z:yaw:pitch" }`。

迁移流程：

1. 先完整解析校验 YAML 结构；发现缺少密码/UUID 非法/重复 UUID/非列表等损坏数据时中止并输出明确错误，原始文件保持不动。
2. 复制所有旧文件到 `backups/legacy-<时间戳>/`，再写入数据库。
3. 明文密码逐个转换为 PBKDF2 哈希；日志与异常信息不包含密码。
4. 账号按 UUID 去重导入，白名单按小写名称去重导入，位置写入对应账号。
5. 校验账号数量、账号存在性、密码哈希格式、白名单完整性、位置回读一致性；校验通过后才移除旧文件。
6. 任一步失败：原始旧文件保留；可修复后重启重试（已导入账号会按 UUID 安全跳过，白名单 upsert 幂等）。

> 安全提醒：迁移前备份目录中仍保留旧版明文密码文件，这是为了满足“迁移前备份原始数据、失败可回滚”。确认迁移成功并完成备份保管后，请限制 `backups/` 目录访问权限并删除旧的明文备份。插件不会在日志中输出这些密码。

旧配置文件 `login-config.yml`、`password-policy-config.yml` 不会自动映射到新配置；请参考新生成的中文配置重新填写一次，避免旧开关语义不同造成误解。

## 构建方法

要求：Gradle Wrapper 会使用 Gradle 8.14.3；JDK 17 或 21 均可（已在两者上运行完整测试）。项目字节码目标为 Java 17（`options.release = 17`）。

```powershell
# Windows PowerShell / CMD
.\gradlew.bat clean build

# Linux / macOS
./gradlew clean build
```

产物：

```text
RainyLogin/build/libs/RainyLogin-2.0.0.jar
```

`build` 会自动执行 `test`（JUnit 5 单元测试 + MockBukkit 端到端集成测试）与 `shadowJar`（将 SQLite JDBC、MySQL Connector/J 及其必要服务文件打入插件 JAR；Spigot/Paper/Purpur API 不打入）。

> 如果本机默认 `java` 为 JDK 25 而 Gradle 8.14 不支持以 JDK 25 运行，请将 `JAVA_HOME` 指向 JDK 17/21。例如本项目验证环境：
> ```powershell
> $env:JAVA_HOME = 'D:\Program Files\JetBrains\GoLand 2024.3\jbr'  # 也可以是任意 JDK 21
> .\gradlew.bat clean build
> ```
> 插件在 Minecraft 1.20.1 服务端上运行只需要 Java 17+；构建工具本身不要求与服务端同版本。

### 多版本 API 编译检查

默认构建使用 Spigot API 1.20.1。可用以下命令验证较新 API 下的源码兼容性（参数带引号以避免 PowerShell 解析 `=` 后的小数点）：

```powershell
# Spigot 1.21.1 API（需要 JDK 21，字节码 release 设为 21）
.\gradlew.bat :RainyLogin:compileJava "-PapiFlavor=spigot" "-PspigotApiVersion=1.21.1-R0.1-SNAPSHOT" "-PcompileRelease=21" --rerun-tasks

# Paper 1.21.4 API（需要 JDK 21）
.\gradlew.bat :RainyLogin:compileJava "-PapiFlavor=paper" "-PpaperApiVersion=1.21.4-R0.1-SNAPSHOT" "-PcompileRelease=21" --rerun-tasks

# Purpur API（仓库访问可能较慢；仅源码编译检查）
.\gradlew.bat :RainyLogin:compileJava "-PapiFlavor=purpur" "-PpurpurApiVersion=1.20.1-R0.1-SNAPSHOT" --rerun-tasks

# 检查后恢复默认 1.20.1 构建
.\gradlew.bat :RainyLogin:compileJava --rerun-tasks
```

### 真实服务端冒烟测试

仓库提供 ASCII 兼容的 PowerShell 冒烟脚本（默认使用 RCON 在游戏控制台外验证，不依赖玩家客户端）：

```powershell
.\scripts\smoke-test-server.ps1 `
  -ServerJar 'C:\path\to\paper-1.20.1.jar' `
  -WorkDirectory 'C:\temp\rainylogin-smoke-1201' `
  -JavaExecutable 'C:\path\to\jdk-21\bin\java.exe' `
  -PluginJar '.\RainyLogin\build\libs\RainyLogin-2.0.0.jar' `
  -SeedLegacy
```

脚本会复制 JAR、生成测试服务端配置与 EULA、启动服务端、通过 RCON 执行 `rainylogin info/help/reload/backup`、等待备份文件生成、校验旧数据迁移备份，并发送 `stop` 检查正常关闭。1.20.1 / 1.21.4 的冒烟脚本均预期输出 `SMOKE_TEST_OK`。

## 测试体系

- **单元测试**：PBKDF2 正确性/随机盐/参数升级、密码策略所有规则、失败限制与自动恢复、认证状态机与 generation/操作令牌隔离、会话令牌随机性/摘要/轮换/过期/IP 绑定/并发策略/重启失效、命令别名/大小写/空白/命名空间白名单、命令参数数量、默认资源与消息键完整性、SQLite 账号/会话/白名单读写、旧数据迁移成功与损坏场景、验证码生成/一次性消费/错误次数/过期/冷却/自动刷新、验证码 31 字符点阵完整性与可读像素/确定性渲染、背包隐私客户端数据包调用/失败不回退修改真实背包。
- **MockBukkit 集成测试**（`PluginIntegrationTest`）：真实加载插件，触发加入、地图验证码生成与客户端显示、不写入真实背包、原物品保留、缺少/错误/正确验证码、未登录移动与命令拦截、注册自动登录、注销后进入空背包显示、真实物品保持不变、登录成功/管理员重置/注销后的隐藏与恢复状态、默认关闭会话、显式开启后的同 IP 会话重连、IP 自动登录默认关闭与 IP 变化回退密码、关闭验证码后的两参数注册。
- **真实服务端矩阵**：Paper 1.20.1–26.4 全部 21 个官方正式版本的启动/命令/备份/旧数据迁移/关闭；1.20.1–26.1.2 共 18 个版本额外通过 headless 客户端空背包隐藏与登录后恢复测试；26.2–26.4 额外通过 NMS 数据包映射与空槽 AIR 同步探针。

运行测试：

```powershell
.\gradlew.bat test
```

## 常见问题

**Q：玩家忘记密码怎么办？**  
A：让游戏内管理员执行 `/rainylogin resetpassword <玩家>`，管理员会收到随机临时密码；把临时密码通过安全渠道告诉玩家，玩家登录后按提示用 `/changepassword` 修改。重置操作不会显示原密码，也不能在控制台执行以避免临时密码进入日志。

**Q：服务器重启后为什么还需要重新登录？**  
A：启用会话登录时，会话令牌原文只保存在内存，数据库仅保存摘要镜像；重启后旧令牌全部失效是有意的安全设计。默认配置下会话登录本身已关闭，任何时候重进都需要输入密码。

**Q：会话自动登录是按 IP 判断的吗？内网穿透服务器能用吗？**  
A：不是单纯按 IP 判断。会话登录检查的是“服务端内存中的随机会话令牌 + UUID + 有效期”，`session.bind-ip` 只是额外的 IP 绑定条件；IP 自动登录则是另一项独立功能（`ip-login.enabled`，默认关闭）。内网穿透/反向代理后，服务端看到的连接地址通常都是 `127.0.0.1`，此时 IP 绑定失去区分意义。出于开箱即用和安全考虑，`session.enabled` 与 `ip-login.enabled` 默认都关闭；如果确实需要会话免密重进，请先让代理层正确传递玩家真实 IP，再自行评估是否开启。

**Q：如何关闭某个保护功能？**  
A：在 `config.yml` 的 `protection` 下把对应开关设为 `false`，执行 `/rainylogin reload` 即可。例如关闭聊天限制：`protection.prevent-chat: false`。

**Q：验证码地图会不会进背包、吞掉我手上的物品？**  
A：不会。地图只是通过虚拟装备包发送到客户端显示，服务端背包从头到尾没有地图，也没有替换/消耗你的物品；验证码期间会临时锁定背包与手持操作，避免客户端在虚拟地图状态下误操作真实物品，验证完成或退出后重新同步真实主手物品。玩家在验证码期间切换快捷栏也是允许的，插件会把虚拟地图重新显示到新选中的槽位。

**Q：验证码看不清或没有显示地图怎么办？**  
A：验证码为 5 位大写字母/数字（不含 `I/L/O/0/1`），`/register` 输入时可以不区分大小写；如果地图过期或输错 3 次，系统会自动刷新并重新发送。地图依赖客户端正常渲染 `filled_map`，使用会替换原版地图模型/屏蔽地图的资源包时可能看不到画面，请在资源包中保留原版地图渲染或临时关闭 `captcha.enabled`。

**Q：已注册但未登录时，别人能看到我的背包吗？**  
A：默认看不到。`privacy.hide-inventory-until-login: true` 时，插件只向未登录玩家的客户端发送空背包与空装备数据，服务端真实背包、装备与存档没有任何修改；登录成功后重新把真实背包数据同步给客户端。若想关闭，改为 `false` 并执行 `/rainylogin reload`。

**Q：空背包是怎么实现的？服务器断电会丢物品吗？**  
A：不会改动物品，因此不存在断电丢数据的问题。插件通过服务端自带的数据包发送“容器 0 的 46 个槽位全为空”给客户端，并临时锁定背包与手持操作；服务端 `PlayerInventory` 从头到尾没有清空或覆盖。该数据包兼容 Spigot 与 Paper 的两种 NMS 映射，不需要其他插件。

**Q：不想要验证码、想保持原来的两参数注册怎么办？**  
A：在 `config.yml` 中将 `captcha.enabled` 设为 `false`，执行 `/rainylogin reload`，`/register <密码> <确认密码>` 即可继续使用；默认开启是为了开箱即用防假人/批量脚本注册。

**Q：如何允许未登录玩家执行更多命令？**  
A：在 `protection.command-whitelist` 中添加命令名或别名，插件会自动展开该命令的全部别名并规范大小写/命名空间；也可以把权限节点 `rainylogin.protection.command-bypass` 授予特定管理员，或在配置中改为自己的权限节点。

**Q：为什么改完 `database.yml` 后 `/rainylogin reload` 没生效？**  
A：数据库连接与连接池不能安全热切换；重载会给出警告并保留旧连接，需重启服务器使 `database.yml` 生效。

**Q：`/rainylogin status` 或账号详情显示的状态是什么含义？**  
A：`未注册` 尚未设密码；`未登录` 已注册待验证；`正在验证` 后台操作进行中；`已登录` 可正常游戏；`登录受限` 连续失败达到上限，临时限制到期后会自动回到未登录；离线玩家在账号详情中显示 `离线`。

**Q：为什么日志里看不到密码或完整哈希？**  
A：这是强制的安全约束；调试模式也只额外输出失败次数/堆栈，不会打印密码、哈希原文、数据库密码或临时密码。

**Q：旧配置为什么不直接沿用？**  
A：旧版的 `login-config.yml`、`password-policy-config.yml` 字段含义和新实现不同（例如旧版 IP 登录默认逻辑不同），自动映射容易造成安全误配；请参考新中文配置手动填写一次。旧账号/白名单/位置数据会自动迁移。

**Q：Spigot 与 Paper 都能用吗？**  
A：核心只使用 Bukkit API；登录前空背包为了不改真实背包，通过反射调用服务端自带的两种映射数据包类，不引入 ProtocolLib 等第三方插件。已通过 Spigot API 1.20.1/1.21.1 与 Paper API 1.21.4 编译检查；Paper 1.20.1–26.4 全部 21 个官方正式版本通过真实启动/命令/备份/迁移/关闭冒烟，其中 1.20.1–26.1.2 共 18 个版本完成 headless 客户端空背包与登录恢复验证，26.2–26.4 完成 NMS 映射探针验证。Spigot/Purpur 实机部署前建议用仓库冒烟脚本再验证一次。

**Q：MySQL 模式怎么备份？**  
A：自动/手动文件备份目前针对默认 SQLite（`VACUUM INTO`）。MySQL/MariaDB 模式会在日志与 `/rainylogin backup` 返回中提示跳过文件备份，请使用数据库自身的备份方案（例如 `mysqldump` 或云数据库快照）。

## 项目结构

```text
RainyLogin/
├── build.gradle
├── src/main/java/com/rainy/login/
│   ├── RainyLoginPlugin.java        # 入口与依赖装配
│   ├── auth/                        # 认证状态、登录/注册/改密/管理业务
│   ├── captcha/                     # 地图验证码状态机、渲染、虚拟显示与物品锁定
│   ├── command/                     # 玩家命令、管理员命令、参数规则
│   ├── config/                      # 强类型配置、中文消息、重载
│   ├── listener/                    # 连接门禁、生命周期、保护监听
│   ├── migration/                   # 旧版 YAML 数据迁移
│   ├── model/                       # 账号、位置、会话、白名单模型
│   ├── privacy/                     # 客户端空背包数据包、隐藏状态与交互锁定
│   ├── protection/                  # 命令白名单解析
│   ├── security/                    # PBKDF2、密码策略、失败限制
│   ├── service/                     # 白名单、备份、审计
│   ├── session/                     # 随机会话令牌与会话恢复
│   ├── storage/                     # Repository、JDBC、连接池、建表
│   └── util/                        # 异步执行器、临时密码生成
├── src/main/resources/              # plugin.yml 与 4 个中文配置
└── src/test/java/                   # JUnit 5 + MockBukkit 测试
```

历史机器人模块、空的公共模块目录及源码已删除；`settings.gradle` 仅保留 `RainyLogin` 单模块。根目录许可证文件保持不变。

## 许可证

本项目沿用原项目的 **GNU Affero General Public License v3.0（AGPL-3.0）**，完整条款见根目录 [LICENSE](LICENSE)。请保留原始版权与许可证信息，并遵守 AGPL-3.0 对分发与网络提供服务时的源码开放要求。
