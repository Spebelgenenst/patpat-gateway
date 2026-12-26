package net.lopymine.patpat.client.gateway;

import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import net.lopymine.patpat.client.gateway.GatewayProtocol.*;
import org.jetbrains.annotations.Nullable;

/**
 * Connection to one gateway, which reconnects by itself until it's closed or the gateway refuses us.
 * Doesn't depend on Minecraft.
 * <p>
 * All state is changed only by the {@link #executor}, so callbacks of the listener are called by its thread.
 */
public class GatewayConnection {

	/** The gateway pings us every 30 seconds. */
	private static final Duration SILENCE_TIMEOUT = Duration.ofSeconds(90);
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
	private static final int MAX_RECONNECT_SECONDS = 60;
	private static final int MAX_MESSAGE_LENGTH = 256 * 1024;
	/** The gateway doesn't want us back after these close codes. */
	private static final int FIRST_FATAL_CODE = 4000;
	private static final int LAST_FATAL_CODE = 4099;

	private final HttpClient client;
	private final ScheduledExecutorService executor;
	private final URI uri;
	private final String password;
	private final Account account;
	private final String modVersion;
	private final Listener listener;

	private volatile State state = State.CONNECTING;
	private volatile String problem;
	private volatile List<GatewayPlayer> players = List.of();
	/** Null while we aren't connected. */
	private Attempt attempt;
	private int failures;

	public enum State {
		CONNECTING,
		CONNECTED,
		/** Waits to try again. */
		RECONNECTING,
		/** The gateway refused us, for example because of a wrong password. */
		REFUSED,
		CLOSED
	}

	public interface Listener {

		void onPat(GatewayPat pat);

		void onConnected();

		void onRefused(String reason);

		void onDebug(String message);

	}

	public GatewayConnection(HttpClient client, ScheduledExecutorService executor, URI uri, String password, Account account, String modVersion, Listener listener) {
		this.client     = client;
		this.executor   = executor;
		this.uri        = uri;
		this.password   = password;
		this.account    = account;
		this.modVersion = modVersion;
		this.listener   = listener;
	}

	public void open() {
		this.executor.execute(this::connect);
	}

	public void close() {
		this.executor.execute(() -> {
			this.state = State.CLOSED;
			this.players = List.of();
			if (this.attempt != null) {
				this.attempt.close();
				this.attempt = null;
			}
		});
	}

	/** Does nothing if we aren't connected, old pats aren't interesting after a reconnect. */
	public void send(String message) {
		this.executor.execute(() -> {
			if (this.state == State.CONNECTED && this.attempt != null) {
				this.attempt.send(message);
			}
		});
	}

	public State getState() {
		return this.state;
	}

	/** Reason of the last failure, null if there was none. */
	@Nullable
	public String getProblem() {
		return this.problem;
	}

	public List<GatewayPlayer> getPlayers() {
		return this.players;
	}

	private void connect() {
		if (this.state == State.CLOSED) {
			return;
		}
		this.state = State.CONNECTING;
		Attempt current = new Attempt();
		this.attempt = current;
		this.client.newWebSocketBuilder()
				.connectTimeout(CONNECT_TIMEOUT)
				.buildAsync(this.uri, current)
				.whenCompleteAsync((socket, error) -> {
					if (error != null) {
						this.onDisconnected(current, -1, describe(error));
					} else if (this.attempt != current) {
						socket.abort();
					}
				}, this.executor);
	}

	private void onDisconnected(Attempt closed, int code, String reason) {
		if (this.attempt != closed) {
			return;
		}
		this.attempt = null;
		closed.close();
		this.players = List.of();
		this.problem = reason;
		if (code >= FIRST_FATAL_CODE && code <= LAST_FATAL_CODE) {
			this.state = State.REFUSED;
			this.listener.onRefused(reason);
			return;
		}
		this.state = State.RECONNECTING;
		// 2, 4, 8, ... seconds and a bit of randomness, so that not everybody comes back at once after a restart
		int seconds = Math.min(MAX_RECONNECT_SECONDS, 2 << Math.min(this.failures++, 10));
		long millis = seconds * 1000L + ThreadLocalRandom.current().nextInt(1000);
		this.listener.onDebug("Disconnected from the gateway (%d, %s), trying again in %d ms".formatted(code, reason, millis));
		this.executor.schedule(this::connect, millis, TimeUnit.MILLISECONDS);
	}

	private void onMessage(Attempt current, String text) {
		if (this.attempt != current) {
			return;
		}
		try {
			JsonObject json = JsonParser.parseString(text).getAsJsonObject();
			switch (json.get("type").getAsString()) {
				case "challenge" -> this.login(current, json);
				case "welcome" -> {
					this.failures = 0;
					this.problem  = null;
					this.state    = State.CONNECTED;
					this.listener.onConnected();
				}
				case "players" -> this.players = GatewayProtocol.readPlayers(json);
				case "pat" -> this.listener.onPat(GatewayProtocol.readPat(json));
				default -> this.listener.onDebug("Ignored unknown message: " + text);
			}
		} catch (RuntimeException e) {
			this.listener.onDebug("Ignored invalid message: " + text + ", " + e);
		}
	}

	private void login(Attempt current, JsonObject challenge) {
		String serverNonce = challenge.get("nonce").getAsString();
		String clientNonce = GatewayProtocol.randomNonce();
		boolean onlineMode = challenge.get("onlineMode").getAsBoolean();
		boolean passwordRequired = challenge.get("password").getAsBoolean();
		String proof = passwordRequired ? GatewayProtocol.passwordProof(this.password, serverNonce, clientNonce, this.account.name()) : null;
		String login = GatewayProtocol.writeLogin(this.account, this.modVersion, clientNonce, proof);

		if (!onlineMode) {
			current.send(login);
			return;
		}
		// Asks Mojang, which can take a while, so it doesn't run on our single thread
		CompletableFuture.runAsync(() -> {
			try {
				this.account.joiner().joinServer(GatewayProtocol.mojangServerId(serverNonce, clientNonce));
			} catch (Exception e) {
				throw new CompletionException(e);
			}
		}).whenCompleteAsync((ignored, error) -> {
			if (error != null) {
				this.onDisconnected(current, -1, "Failed to verify the Minecraft account: " + describe(error));
			} else {
				current.send(login);
			}
		}, this.executor);
	}

	private static String describe(Throwable error) {
		Throwable cause = error;
		while (cause instanceof CompletionException && cause.getCause() != null) {
			cause = cause.getCause();
		}
		if (cause instanceof HttpConnectTimeoutException) {
			return "Connection timed out";
		}
		if (cause instanceof ConnectException) {
			// Has no message if the host is unknown or nothing is reachable there
			return cause.getCause() instanceof UnresolvedAddressException ? "Unknown host" : "No answer, is the gateway running and its port open?";
		}
		String message = cause.getMessage();
		return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
	}

	/** One try to connect and the socket which it results in. */
	private final class Attempt implements WebSocket.Listener {

		private final StringBuilder text = new StringBuilder();
		private WebSocket socket;
		private CompletableFuture<?> lastSend = CompletableFuture.completedFuture(null);
		private ScheduledFuture<?> watchdog;
		private volatile long lastActivity = System.nanoTime();

		private void send(String message) {
			if (this.socket == null) {
				return;
			}
			// The socket allows only one send at a time
			this.lastSend = this.lastSend.thenCompose(ignored -> this.socket.sendText(message, true));
		}

		private void close() {
			if (this.watchdog != null) {
				this.watchdog.cancel(false);
			}
			if (this.socket != null && !this.socket.isOutputClosed()) {
				WebSocket closing = this.socket;
				this.lastSend
						.thenCompose(ignored -> closing.sendClose(WebSocket.NORMAL_CLOSURE, ""))
						.orTimeout(5, TimeUnit.SECONDS)
						.whenComplete((ignored, error) -> closing.abort());
			}
		}

		@Override
		public void onOpen(WebSocket socket) {
			GatewayConnection.this.executor.execute(() -> {
				this.socket = socket;
				if (GatewayConnection.this.attempt != this) {
					this.close();
					return;
				}
				this.watchdog = GatewayConnection.this.executor.scheduleWithFixedDelay(() -> {
					if (System.nanoTime() - this.lastActivity > SILENCE_TIMEOUT.toNanos()) {
						GatewayConnection.this.onDisconnected(this, -1, "Gateway doesn't respond");
					}
				}, 10, 10, TimeUnit.SECONDS);
			});
			socket.request(1);
		}

		@Override
		public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
			this.lastActivity = System.nanoTime();
			this.text.append(data);
			if (this.text.length() > MAX_MESSAGE_LENGTH) {
				this.disconnected(-1, "Message is too long");
				return null;
			}
			if (last) {
				String message = this.text.toString();
				this.text.setLength(0);
				GatewayConnection.this.executor.execute(() -> GatewayConnection.this.onMessage(this, message));
			}
			socket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onPing(WebSocket socket, ByteBuffer message) {
			// The pong is sent automatically
			this.lastActivity = System.nanoTime();
			socket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
			this.disconnected(code, reason.isBlank() ? "Connection closed" : reason);
			return null;
		}

		@Override
		public void onError(WebSocket socket, Throwable error) {
			this.disconnected(-1, describe(error));
		}

		private void disconnected(int code, String reason) {
			GatewayConnection.this.executor.execute(() -> GatewayConnection.this.onDisconnected(this, code, reason));
		}
	}

}
