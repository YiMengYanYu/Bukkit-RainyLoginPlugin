package com.rainy.login.privacy;

import org.bukkit.entity.Player;

/**
 * 仅向客户端发送“空背包数据”的抽象，不包含任何服务端背包修改操作。
 */
public interface ClientInventorySender {

    /**
     * 向指定玩家的客户端发送空的玩家背包内容数据（容器 0，46 个槽位）。
     * 服务端真实背包、末影箱、装备与持久化数据都不会被修改。
     *
     * @return 数据包成功发出时返回 true
     */
    boolean sendEmptyInventory(Player player);
}
