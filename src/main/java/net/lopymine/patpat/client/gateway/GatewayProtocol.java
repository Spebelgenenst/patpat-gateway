package net.lopymine.patpat.client.gateway;

import com.google.gson.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jetbrains.annotations.Nullable;

/**
 * Messages and hashes of the gateway protocol, described in PROTOCOL.md of the patpat-gateway-server repository.
 * Doesn't depend on Minecraft.
 */
public final class GatewayProtocol {

	public static final int VERSION = 1;
	public static final int DEFAULT_PORT = 25580;
	public static final int UNKNOWN_ENTITY_ID = -1;

	private static final SecureRandom RANDOM = new SecureRandom();

	private GatewayProtocol() {
		throw new IllegalStateException("Utility class");
	}

	/** Who we are, {@code joinServer} is called with the server id if the gateway wants to verify the account. */
	public record Account(UUID uuid, String name, SessionJoiner joiner) {}

	@FunctionalInterface
	public interface SessionJoiner {

		void joinServer(String serverId) throws Exception;

	}

	public record GatewayPlayer(UUID uuid, String name) {}

	/**
	 * @param who   null if the pat comes from the console of the gateway
	 * @param whoId network id of the player, as seen by themselves
	 */
	public record GatewayPat(UUID entityUuid, int entityId, String entityType, @Nullable GatewayPlayer who, int whoId) {}

	/** Accepts "host", "host:port", "ws://host:port/path" and "wss://host:port/path". */
	public static URI parseAddress(String address) {
		String value = address.strip();
		try {
			if (value.startsWith("ws://") || value.startsWith("wss://")) {
				URI uri = new URI(value);
				if (uri.getHost() != null) {
					return uri;
				}
			} else if (!value.contains("/")) {
				URI uri = new URI("ws://" + value);
				if (uri.getHost() != null && uri.getUserInfo() == null) {
					return uri.getPort() == -1 ? new URI("ws://" + uri.getHost() + ":" + DEFAULT_PORT) : uri;
				}
			}
		} catch (URISyntaxException ignored) {
			// Handled below
		}
		throw new IllegalArgumentException("Invalid gateway address: " + address);
	}

	public static String randomNonce() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	/**
	 * Server id for the Mojang session check. It's a hash with our own randomness in it, so a malicious gateway can't
	 * choose a value that would let it log in to another Minecraft server as us.
	 */
	public static String mojangServerId(String serverNonce, String clientNonce) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-1");
			return HexFormat.of().formatHex(digest.digest(("patpat-gateway:" + serverNonce + ":" + clientNonce).getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Proves that we know the password without sending it. */
	public static String passwordProof(String password, String serverNonce, String clientNonce, String playerName) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(password.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal((serverNonce + ":" + clientNonce + ":" + playerName).getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	public static String writeLogin(Account account, String modVersion, String nonce, @Nullable String proof) {
		JsonObject json = new JsonObject();
		json.addProperty("type", "login");
		json.addProperty("protocol", VERSION);
		json.addProperty("mod", modVersion);
		json.addProperty("name", account.name());
		json.addProperty("uuid", account.uuid().toString());
		json.addProperty("nonce", nonce);
		if (proof != null) {
			json.addProperty("proof", proof);
		}
		return json.toString();
	}

	public static String writePat(UUID entityUuid, int entityId, String entityType, int selfId) {
		JsonObject entity = new JsonObject();
		entity.addProperty("uuid", entityUuid.toString());
		entity.addProperty("id", entityId);
		entity.addProperty("type", entityType);

		JsonObject json = new JsonObject();
		json.addProperty("type", "pat");
		json.add("entity", entity);
		json.addProperty("selfId", selfId);
		return json.toString();
	}

	public static GatewayPat readPat(JsonObject json) {
		JsonObject entity = json.getAsJsonObject("entity");
		JsonObject who = json.getAsJsonObject("who");
		return new GatewayPat(
				UUID.fromString(entity.get("uuid").getAsString()),
				entity.get("id").getAsInt(),
				entity.get("type").getAsString(),
				who == null ? null : readPlayer(who),
				who == null ? UNKNOWN_ENTITY_ID : who.get("id").getAsInt()
		);
	}

	public static List<GatewayPlayer> readPlayers(JsonObject json) {
		List<GatewayPlayer> players = new ArrayList<>();
		for (JsonElement element : json.getAsJsonArray("players")) {
			players.add(readPlayer(element.getAsJsonObject()));
		}
		return List.copyOf(players);
	}

	private static GatewayPlayer readPlayer(JsonObject json) {
		return new GatewayPlayer(UUID.fromString(json.get("uuid").getAsString()), json.get("name").getAsString());
	}

}
