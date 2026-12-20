package com.example;

import java.util.concurrent.atomic.AtomicInteger;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

import net.minecraft.server.MinecraftServer;

import org.geysermc.mcprotocollib.network.Session;
import org.geysermc.mcprotocollib.network.event.session.ConnectedEvent;
import org.geysermc.mcprotocollib.network.event.session.DisconnectedEvent;
import org.geysermc.mcprotocollib.network.event.session.PacketErrorEvent;
import org.geysermc.mcprotocollib.network.event.session.SessionAdapter;
import org.geysermc.mcprotocollib.network.factory.ClientNetworkSessionFactory;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.session.ClientNetworkSession;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundPingPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundPongPacket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TemplateMod implements ModInitializer {
	public static final String MOD_ID = "template-mod";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	// EDIT THIS: the bot's username (offline-mode, so anything works)
	private static final String BOT_NAME = "Steve_2009";

	private static volatile boolean running = false;
	private static volatile Session session;
	private static volatile long lastAttempt = 0;

	@Override
	public void onInitialize() {
		LOGGER.info("[Bot] mod loaded");

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			running = true;
			startWatchdog(server);
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			running = false;
			Session s = session;
			if (s != null) {
				s.disconnect("server stopping");
			}
		});

		// Every time the bot joins: make him invincible and unmovable.
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			String name = handler.getPlayer().getName().getString();
			if (!BOT_NAME.equals(name)) {
				return;
			}
			String[] cmds = {
				"gamemode creative " + name,
				"effect give " + name + " minecraft:resistance infinite 255 true",
				"attribute " + name + " minecraft:knockback_resistance base set 1",
				"attribute " + name + " minecraft:explosion_knockback_resistance base set 1",
				"team add bots",
				"team modify bots collisionRule never",
				"team join bots " + name
			};
			for (String c : cmds) {
				try {
					server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), c);
				} catch (Throwable e) {
					LOGGER.warn("[Bot] command failed: {}", c, e);
				}
			}
			LOGGER.info("[Bot] applied invincible setup to {}", name);
		});
	}

	// Checks every few seconds and rejoins the bot if he is not connected.
	private static void startWatchdog(MinecraftServer server) {
		Thread t = new Thread(() -> {
			try {
				Thread.sleep(5000);
			} catch (InterruptedException ignored) {
				return;
			}
			while (running) {
				try {
					Session s = session;
					boolean alive = s != null && s.isConnected();
					if (!alive && System.currentTimeMillis() - lastAttempt > 8000) {
						connect(server);
					}
				} catch (Throwable e) {
					LOGGER.error("[Bot] failed to connect", e);
				}
				try {
					Thread.sleep(3000);
				} catch (InterruptedException ignored) {
					return;
				}
			}
		}, "keepawake-bot");
		t.setDaemon(true);
		t.start();
	}

	private static void connect(MinecraftServer server) {
		lastAttempt = System.currentTimeMillis();
		Session old = session;
		if (old != null) {
			try {
				old.disconnect("reconnecting");
			} catch (Throwable ignored) {
			}
		}

		int port = server.getPort();
		LOGGER.info("[Bot] {} joining 127.0.0.1:{}", BOT_NAME, port);

		MinecraftProtocol protocol = new MinecraftProtocol(BOT_NAME);
		ClientNetworkSession client = ClientNetworkSessionFactory.factory()
			.setAddress("127.0.0.1", port)
			.setProtocol(protocol)
			.create();
		session = client;

		AtomicInteger seen = new AtomicInteger();
		client.addListener(new SessionAdapter() {
			@Override
			public void connected(ConnectedEvent event) {
				LOGGER.info("[Bot] socket connected");
			}

			@Override
			public void packetReceived(Session s, Packet packet) {
				// The server pings during login/play and waits for a pong. The library does not answer it.
				if (packet instanceof ClientboundPingPacket ping) {
					s.send(new ServerboundPongPacket(ping.getId()));
				}
				if (seen.incrementAndGet() <= 40) {
					LOGGER.info("[Bot] got packet {}", packet.getClass().getSimpleName());
				}
			}

			@Override
			public void packetError(PacketErrorEvent event) {
				LOGGER.error("[Bot] packet error on {}", event.getPacketClass(), event.getCause());
			}

			@Override
			public void disconnected(DisconnectedEvent event) {
				LOGGER.info("[Bot] disconnected, reason: {}", event.getReason());
				if (event.getCause() != null) {
					LOGGER.error("[Bot] disconnect cause", event.getCause());
				}
			}
		});
		client.connect();
	}
}
