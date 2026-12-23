package net.lopymine.patpat.client.gateway;

//? if fabric {

import com.google.gson.JsonParser;
import java.util.UUID;
import net.lopymine.patpat.client.gateway.GatewayProtocol.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class GatewayProtocolTests {

	@Test
	void parsesAddresses() {
		assertEquals("ws://example.com:25580", GatewayProtocol.parseAddress(" example.com ").toString());
		assertEquals("ws://example.com:1234", GatewayProtocol.parseAddress("example.com:1234").toString());
		assertEquals("ws://127.0.0.1:25580", GatewayProtocol.parseAddress("127.0.0.1").toString());
		assertEquals("ws://[::1]:25580", GatewayProtocol.parseAddress("[::1]").toString());
		assertEquals("wss://example.com/patpat", GatewayProtocol.parseAddress("wss://example.com/patpat").toString());
		for (String invalid : new String[]{"", "   ", "http://example.com", "a b", "example.com:port", "user@example.com", "ws://"}) {
			assertThrows(IllegalArgumentException.class, () -> GatewayProtocol.parseAddress(invalid), invalid);
		}
	}

	/** The gateway has a test with the same values, both sides must calculate the same hashes. */
	@Test
	void calculatesKnownHashes() {
		String serverNonce = "0123456789abcdef0123456789abcdef";
		String clientNonce = "fedcba9876543210fedcba9876543210";
		assertEquals("4d73c888f90e50f21e27b7f4c98b8b85baf29fa5", GatewayProtocol.mojangServerId(serverNonce, clientNonce));
		assertEquals("62eac4b770a537bd292db8c2776bafd9e94ee5129965db386a27b789ca7eb297", GatewayProtocol.passwordProof("pässword", serverNonce, clientNonce, "Alice"));
	}

	@Test
	void readsPats() {
		UUID wolf = UUID.randomUUID();
		UUID alice = UUID.randomUUID();
		String entity = "\"entity\":{\"uuid\":\"%s\",\"id\":42,\"type\":\"minecraft:wolf\"}".formatted(wolf);
		assertEquals(
				new GatewayPat(wolf, 42, "minecraft:wolf", new GatewayPlayer(alice, "Alice"), 7),
				GatewayProtocol.readPat(JsonParser.parseString("{%s,\"who\":{\"uuid\":\"%s\",\"name\":\"Alice\",\"id\":7}}".formatted(entity, alice)).getAsJsonObject())
		);
		assertEquals(
				new GatewayPat(wolf, 42, "minecraft:wolf", null, GatewayProtocol.UNKNOWN_ENTITY_ID),
				GatewayProtocol.readPat(JsonParser.parseString("{%s}".formatted(entity)).getAsJsonObject())
		);
	}

}
//?}
