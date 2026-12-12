package com.sjims.weldclient.mixin;

import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ServerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The server a connection is to, during the handshake: {@code Minecraft.getCurrentServer()} only knows it
 * once the game has joined, after the configuration phase the handshake runs in.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public interface ListenerAccessor {
	@Accessor("serverData")
	ServerData weld$serverData();
}
