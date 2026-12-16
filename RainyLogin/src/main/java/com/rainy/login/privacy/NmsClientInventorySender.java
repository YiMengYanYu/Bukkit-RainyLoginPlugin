package com.rainy.login.privacy;

import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 兼容 Spigot 映射与 Mojang 映射的客户端空背包数据包发送器。
 *
 * 通过反射使用服务端自带的 NMS 类，不依赖 NMS 编译期 artifact、ProtocolLib 或其他插件：
 * - Spigot 1.20.1 / 1.21.x：EntityPlayer.c (PlayerConnection) + PacketPlayOutWindowItems
 * - Paper 1.20.5+ / 1.21.x：ServerPlayer.connection (ServerGamePacketListenerImpl)
 *   + ClientboundContainerSetContentPacket
 *
 * 仅构造并发送一个客户端数据包，从不读取或写入服务端 PlayerInventory。
 */
public final class NmsClientInventorySender implements ClientInventorySender {

    private static final int PLAYER_INVENTORY_MENU_SLOTS = 46;

    private final Logger logger;
    private volatile Mapping mapping;
    private volatile boolean failureLogged;

    public NmsClientInventorySender(Logger logger) {
        this.logger = logger;
    }

    @Override
    public boolean sendEmptyInventory(Player player) {
        if (player == null) {
            return false;
        }
        try {
            Mapping resolved = mapping;
            if (resolved == null) {
                synchronized (this) {
                    resolved = mapping;
                    if (resolved == null) {
                        resolved = resolve(player.getClass());
                        mapping = resolved;
                    }
                }
            }
            if (resolved == null) {
                logFailure("未找到当前服务端版本的客户端背包数据包映射");
                return false;
            }
            Object handle = resolved.getHandle.invoke(player);
            if (handle == null) {
                logFailure("CraftPlayer#getHandle 返回空");
                return false;
            }
            Object connection = resolved.connectionField.get(handle);
            if (connection == null) {
                logFailure("无法获取玩家网络连接");
                return false;
            }
            Object emptyStack = resolved.emptyStackField.get(null);
            Object emptyList = resolved.createList.invoke(null, PLAYER_INVENTORY_MENU_SLOTS, emptyStack);
            Object packet = resolved.packetConstructor.newInstance(0, 0, emptyList, emptyStack);
            resolved.sendPacket.invoke(connection, packet);
            return true;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            logFailure("发送客户端空背包数据包失败：" + cause.getMessage());
            return false;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logFailure("解析/发送客户端空背包数据包失败：" + e.getMessage());
            return false;
        }
    }

    private void logFailure(String message) {
        if (!failureLogged) {
            failureLogged = true;
            logger.log(Level.WARNING, "[背包隐私] " + message + "（仅记录一次，详细原因可开启调试模式）");
        }
    }

    private Mapping resolve(Class<?> craftPlayerClass) throws ReflectiveOperationException {
        ClassLoader loader = craftPlayerClass.getClassLoader();
        Class<?> itemStackClass = loadRequired(loader, "net.minecraft.world.item.ItemStack");
        Class<?> nonNullListClass = loadRequired(loader, "net.minecraft.core.NonNullList");
        Class<?> packetBaseClass = loadRequired(loader, "net.minecraft.network.protocol.Packet");

        Method getHandle = findGetHandle(craftPlayerClass);
        Field connectionField = findConnectionField(getHandle.getReturnType());
        if (connectionField == null) {
            return null;
        }
        Class<?> packetClass = loadFirst(loader,
                "net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket",
                "net.minecraft.network.protocol.game.PacketPlayOutWindowItems");
        if (packetClass == null) {
            return null;
        }
        Constructor<?> packetConstructor = findPacketConstructor(packetClass, nonNullListClass, itemStackClass);
        Method sendPacket = findSendPacket(connectionField.getType(), packetClass, packetBaseClass);
        Field emptyStackField = findEmptyStackField(itemStackClass);
        Method createList = findCreateListMethod(nonNullListClass, itemStackClass);
        if (packetConstructor == null || sendPacket == null || emptyStackField == null || createList == null) {
            return null;
        }
        return new Mapping(getHandle, connectionField, packetConstructor, sendPacket,
                emptyStackField, createList);
    }

    private static Class<?> loadRequired(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    private static Class<?> loadFirst(ClassLoader loader, String... names) {
        for (String name : names) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException | LinkageError ignored) {
                // 尝试下一种映射
            }
        }
        return null;
    }

    private static Method findGetHandle(Class<?> craftPlayerClass) throws NoSuchMethodException {
        Method method = craftPlayerClass.getMethod("getHandle");
        method.setAccessible(true);
        return method;
    }

    private static Field findConnectionField(Class<?> handleClass) {
        List<Field> candidates = new ArrayList<>();
        for (Class<?> type = handleClass; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String typeName = field.getType().getName();
                if (typeName.endsWith(".PlayerConnection")
                        || typeName.endsWith(".ServerGamePacketListenerImpl")
                        || typeName.endsWith(".ServerCommonPacketListenerImpl")) {
                    candidates.add(field);
                }
            }
        }
        for (String preferred : List.of("connection", "playerConnection", "c")) {
            for (Field field : candidates) {
                if (field.getName().equals(preferred)) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        if (!candidates.isEmpty()) {
            Field field = candidates.get(0);
            field.setAccessible(true);
            return field;
        }
        return null;
    }

    private static Constructor<?> findPacketConstructor(Class<?> packetClass, Class<?> nonNullListClass,
                                                        Class<?> itemStackClass) {
        for (Constructor<?> constructor : packetClass.getDeclaredConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            if (parameters.length == 4
                    && parameters[0] == int.class
                    && parameters[1] == int.class
                    && parameters[2].isAssignableFrom(nonNullListClass)
                    && parameters[3].isAssignableFrom(itemStackClass)) {
                constructor.setAccessible(true);
                return constructor;
            }
        }
        return null;
    }

    private static Method findSendPacket(Class<?> connectionClass, Class<?> packetClass,
                                         Class<?> packetBaseClass) {
        Method best = null;
        int bestScore = -1;
        for (Method method : connectionClass.getMethods()) {
            if (method.getParameterCount() != 1) {
                continue;
            }
            // 某些中间版本（例如 Paper 1.20.2）存在返回 boolean 的入站 Packet 处理方法，
            // 真正发送数据包的方法返回 void，必须过滤掉非 void 重载。
            if (method.getReturnType() != void.class) {
                continue;
            }
            Class<?> parameter = method.getParameterTypes()[0];
            if (!parameter.isAssignableFrom(packetClass) && !parameter.isAssignableFrom(packetBaseClass)) {
                continue;
            }
            if (parameter == Object.class) {
                continue;
            }
            int score = switch (method.getName()) {
                case "sendPacket" -> 5;
                case "send" -> 4;
                case "a" -> 3;
                case "b" -> 3;
                default -> 1;
            };
            if (parameter.getName().endsWith(".Packet")) {
                score += 2;
            }
            if (score > bestScore) {
                best = method;
                bestScore = score;
            }
        }
        if (best != null) {
            best.setAccessible(true);
        }
        return best;
    }

    private static Field findEmptyStackField(Class<?> itemStackClass) throws IllegalAccessException {
        Field fallback = null;
        for (Field field : itemStackClass.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !itemStackClass.isAssignableFrom(field.getType())) {
                continue;
            }
            field.setAccessible(true);
            Object value = field.get(null);
            if (value == null) {
                continue;
            }
            if (isNmsEmpty(value)) {
                return field;
            }
            if (fallback == null && ("EMPTY".equals(field.getName()) || "b".equals(field.getName()))) {
                fallback = field;
            }
        }
        return fallback;
    }

    private static boolean isNmsEmpty(Object stack) {
        for (String name : List.of("isEmpty", "b")) {
            try {
                Method method = stack.getClass().getMethod(name);
                if (method.getReturnType() == boolean.class && Boolean.TRUE.equals(method.invoke(stack))) {
                    return true;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // 尝试下一个映射名
            }
        }
        return false;
    }

    private static Method findCreateListMethod(Class<?> nonNullListClass, Class<?> itemStackClass) {
        for (Method method : nonNullListClass.getMethods()) {
            if (!Modifier.isStatic(method.getModifiers())
                    || !nonNullListClass.isAssignableFrom(method.getReturnType())
                    || method.getParameterCount() != 2
                    || method.getParameterTypes()[0] != int.class
                    || !method.getParameterTypes()[1].isAssignableFrom(itemStackClass)) {
                continue;
            }
            try {
                method.setAccessible(true);
                return method;
            } catch (RuntimeException ignored) {
                // 继续寻找
            }
        }
        return null;
    }

    private record Mapping(
            Method getHandle,
            Field connectionField,
            Constructor<?> packetConstructor,
            Method sendPacket,
            Field emptyStackField,
            Method createList
    ) {
    }
}
