package net.lopymine.patpat.client.gateway;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import lombok.experimental.ExtensionMethod;
import net.lopymine.patpat.client.PatPatClient;
import net.lopymine.patpat.client.config.PatPatClientConfig;
import net.lopymine.patpat.client.config.resourcepack.PlayerConfig;
import net.lopymine.patpat.client.config.sub.PatPatClientGatewayConfig;
import net.lopymine.patpat.client.gateway.GatewayProtocol.*;
import net.lopymine.patpat.client.packet.PatPatClientPacketManager;
import net.lopymine.patpat.client.render.PatPatClientRenderer;
import net.lopymine.patpat.client.render.PatPatClientRenderer.PacketPat;
import net.lopymine.patpat.common.Version;
import net.lopymine.patpat.compat.flashback.FlashbackCompat;
import net.lopymine.patpat.compat.replaymod.ReplayModCompat;
import net.lopymine.patpat.entrypoint.ClientMultiLoader;
import net.lopymine.patpat.extension.*;
import net.lopymine.patpat.logger.PatLogger;
import net.lopymine.patpat.utils.*;
import net.minecraft.ChatFormatting;
import net.minecraft.client.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.*;

/**
 * Exchanges pats with friends through a gateway, while we are playing on servers without the PatPat mod or plugin.
 * <p>
 * All methods have to be called by the client thread.
 */
@ExtensionMethod(EntityExtension.class)
public class PatPatClientGatewayManager {

	public static final PatLogger LOGGER = PatPatClient.LOGGER.extend("GatewayManager");

	private static final int TICKS_PER_SECOND = 20;
	/** Servers need a moment to tell us that they have the PatPat mod or plugin. */
	private static final int TICKS_AFTER_LOGIN = 3 * TICKS_PER_SECOND;
	/** Networks like Hypixel often switch us to another world, which shouldn't interrupt the connection. */
	private static final int SECONDS_BEFORE_DISCONNECT = 15;
	/** Maximal distance between a player and the entity which they pat, if we aren't sure that it's the right one. */
	private static final double MAX_PAT_DISTANCE = 10.0D;

	private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(
			Thread.ofPlatform().name("PatPat Gateway").daemon().factory()
	);

	@Nullable
	private static GatewayConnection connection;
	/** Settings of the current connection, null if there is none. */
	@Nullable
	private static Settings connectionSettings;
	private static int ticksInWorld;

	private record Settings(String address, String password) {}

	public enum Status {
		NOT_CONFIGURED,
		DISABLED,
		INVALID_ADDRESS,
		NOT_IN_MULTIPLAYER,
		/** Server has the PatPat mod or plugin, so the gateway isn't used. */
		NOT_NEEDED,
		CONNECTING,
		CONNECTED,
		RECONNECTING,
		REFUSED
	}

	private PatPatClientGatewayManager() {
		throw new IllegalStateException("Manager class");
	}

	public static void register() {
		ClientMultiLoader.getInstance().registerClientPlayerLogListener((loggedIn) -> {
			ticksInWorld = 0;
			if (!loggedIn) {
				EXECUTOR.schedule(() -> Minecraft.getInstance().execute(() -> {
					if (Minecraft.getInstance().level == null) {
						disconnect();
					}
				}), SECONDS_BEFORE_DISCONNECT, TimeUnit.SECONDS);
			}
		});
		// Every second is enough, it also notices changes of the config
		ClientMultiLoader.getInstance().registerAfterWorldTickListener((level) -> {
			if (++ticksInWorld >= TICKS_AFTER_LOGIN && ticksInWorld % TICKS_PER_SECOND == 0) {
				update();
			}
		});
	}

	private static void update() {
		if (!isActive()) {
			disconnect();
			return;
		}
		PatPatClientGatewayConfig config = PatPatClientConfig.getInstance().getGatewayConfig();
		Settings settings = new Settings(config.getAddress(), config.getPassword());
		if (!settings.equals(connectionSettings)) {
			connect(settings);
		}
	}

	private static void connect(Settings settings) {
		disconnect();
		Minecraft minecraft = Minecraft.getInstance();
		User user = minecraft.getUser();
		Account account = new Account(
				user.getProfileId(),
				user.getName(),
				serverId -> minecraft.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), serverId)
		);
		connectionSettings = settings;
		connection         = new GatewayConnection(
				HTTP_CLIENT,
				EXECUTOR,
				GatewayProtocol.parseAddress(settings.address()),
				settings.password(),
				account,
				Version.CURRENT_MOD_VERSION.toString(),
				new ConnectionListener()
		);
		LOGGER.debug("Connecting to the gateway...");
		connection.open();
	}

	private static void disconnect() {
		if (connection != null) {
			LOGGER.debug("Disconnecting from the gateway...");
			connection.close();
		}
		connection         = null;
		connectionSettings = null;
	}

	/** Connects again, even if the gateway refused us before. */
	public static void reconnect() {
		disconnect();
		if (Minecraft.getInstance().level != null) {
			update();
		}
	}

	/**
	 * Returns true if pats have to be sent through the gateway instead of the Minecraft server.
	 * Doesn't mean that we are connected right now.
	 */
	public static boolean isActive() {
		return switch (getStatus()) {
			case CONNECTING, CONNECTED, RECONNECTING, REFUSED -> true;
			default -> false;
		};
	}

	public static Status getStatus() {
		PatPatClientConfig config = PatPatClientConfig.getInstance();
		PatPatClientGatewayConfig gatewayConfig = config.getGatewayConfig();
		if (gatewayConfig.getAddress().isBlank()) {
			return Status.NOT_CONFIGURED;
		}
		if (!gatewayConfig.isEnabled() || !config.getMainConfig().isModEnabled()) {
			return Status.DISABLED;
		}
		if (!isValidAddress(gatewayConfig.getAddress())) {
			return Status.INVALID_ADDRESS;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level == null || minecraft.getCurrentServer() == null || minecraft.hasSingleplayerServer()) {
			return Status.NOT_IN_MULTIPLAYER;
		}
		if (PatPatClientPacketManager.isSupportedByServer()) {
			return Status.NOT_NEEDED;
		}
		if (connection == null) {
			return Status.CONNECTING;
		}
		return switch (connection.getState()) {
			case CONNECTED -> Status.CONNECTED;
			case RECONNECTING -> Status.RECONNECTING;
			case REFUSED -> Status.REFUSED;
			case CONNECTING, CLOSED -> Status.CONNECTING;
		};
	}

	public static boolean isValidAddress(String address) {
		try {
			GatewayProtocol.parseAddress(address);
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	/** Why we aren't connected, null if there is no reason. */
	@Nullable
	public static String getProblem() {
		return connection == null ? null : connection.getProblem();
	}

	/** Everybody who is connected to the gateway, including us. */
	public static List<GatewayPlayer> getPlayers() {
		return connection == null ? List.of() : connection.getPlayers();
	}

	public static void sendPat(LivingEntity pattedEntity, LocalPlayer player) {
		if (connection == null) {
			LOGGER.debug("Pat isn't sent, because there is no connection to the gateway");
			return;
		}
		LOGGER.debug("Sending pat to the gateway...");
		connection.send(GatewayProtocol.writePat(pattedEntity.getUUID(), pattedEntity.getEntityIntId(), pattedEntity.getTypeId(), player.getEntityIntId()));
	}

	private static void handlePat(GatewayPat pat) {
		if (!isActive()) {
			LOGGER.debug("Gateway pat declined, because the gateway isn't used right now");
			return;
		}
		ClientLevel level = Minecraft.getInstance().level;
		LocalPlayer player = Minecraft.getInstance().player;
		if (level == null || player == null) {
			LOGGER.debug("Gateway pat declined, because world or player is null");
			return;
		}

		Entity whoPatted = findWhoPatted(level, pat);
		LivingEntity pattedEntity = findPattedEntity(level, pat, whoPatted);
		if (pattedEntity == null) {
			LOGGER.debug("Gateway pat declined, because the patted entity isn't in our world");
			return;
		}

		GatewayPlayer who = pat.who();
		if (who != null && PatPatClientPacketManager.isBlocked(who.uuid())) {
			LOGGER.debug("Gateway pat declined, because player is blocked (/patpat-client list)");
			return;
		}
		if (pattedEntity == player && !PatPatClientConfig.getInstance().getMultiPlayerConfig().isPatMeEnabled()) {
			LOGGER.debug("Gateway pat declined, because option 'Pat Me' is disabled");
			return;
		}

		PlayerConfig playerConfig = who == null ? PlayerConfig.of(null, null) : PlayerConfig.of(who.name(), who.uuid());
		PatPatClientRenderer.registerServerPacket(new PacketPat(pattedEntity, playerConfig, player, false));
		if (whoPatted != null) {
			// The Minecraft server didn't send a packet which replay mods could record
			ReplayModCompat.onPat(pattedEntity.getId(), whoPatted.getId());
			FlashbackCompat.onPat(pattedEntity.getId(), whoPatted.getId());
		}
		LOGGER.debug("Gateway pat handled! {}", pat);
	}

	/** Can be null even if the player is next to us, servers show other UUIDs for nicked players. */
	@Nullable
	private static Entity findWhoPatted(ClientLevel level, GatewayPat pat) {
		return pat.who() == null ? null : WorldUtils.getEntity(level, pat.who().uuid());
	}

	@Nullable
	private static LivingEntity findPattedEntity(ClientLevel level, GatewayPat pat, @Nullable Entity whoPatted) {
		if (WorldUtils.getEntity(level, pat.entityUuid()) instanceof LivingEntity livingEntity) {
			return livingEntity;
		}
		// Some servers show another UUID of the same entity to each player. Network ids are usually the same, but every
		// server has an entity with this id, so we have to check that we see the same situation as the player.
		if (whoPatted instanceof Player
				&& level.getEntity(pat.entityId()) instanceof LivingEntity livingEntity
				&& livingEntity != whoPatted
				&& livingEntity.getTypeId().equals(pat.entityType())
				&& livingEntity.distanceTo(whoPatted) <= MAX_PAT_DISTANCE) {
			return livingEntity;
		}
		return null;
	}

	/** Called by the thread of the connection. */
	private static class ConnectionListener implements GatewayConnection.Listener {

		@Override
		public void onPat(GatewayPat pat) {
			Minecraft.getInstance().execute(() -> handlePat(pat));
		}

		@Override
		public void onConnected() {
			LOGGER.info("Connected to the gateway");
		}

		@Override
		public void onRefused(String reason) {
			LOGGER.warn("Gateway refused the connection: {}", reason);
			Minecraft.getInstance().execute(() -> {
				LocalPlayer player = Minecraft.getInstance().player;
				if (player != null) {
					player.sendSystemMessage(ClientCommandExtension.PATPAT_ID.copy()
							.append(CommandText.text("gateway.refused", reason).finish().withStyle(ChatFormatting.RED)));
				}
			});
		}

		@Override
		public void onDebug(String message) {
			LOGGER.debug(message);
		}
	}

}
