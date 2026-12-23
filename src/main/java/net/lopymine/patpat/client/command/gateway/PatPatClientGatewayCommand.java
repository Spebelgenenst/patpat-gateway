//~ client_fabric_commands

package net.lopymine.patpat.client.command.gateway;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.*;
import java.util.stream.Collectors;
import lombok.experimental.ExtensionMethod;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.lopymine.patpat.client.config.PatPatClientConfig;
import net.lopymine.patpat.client.config.sub.PatPatClientGatewayConfig;
import net.lopymine.patpat.client.gateway.GatewayProtocol.GatewayPlayer;
import net.lopymine.patpat.client.gateway.PatPatClientGatewayManager;
import net.lopymine.patpat.client.gateway.PatPatClientGatewayManager.Status;
import net.lopymine.patpat.extension.ClientCommandExtension;
import net.lopymine.patpat.utils.CommandText;
import net.minecraft.ChatFormatting;
import static net.lopymine.patpat.client.command.PatPatClientCommandManager.argument;
import static net.lopymine.patpat.client.command.PatPatClientCommandManager.literal;

@ExtensionMethod(ClientCommandExtension.class)
public class PatPatClientGatewayCommand {

	private PatPatClientGatewayCommand() {
		throw new IllegalStateException("Command class");
	}

	public static LiteralArgumentBuilder<FabricClientCommandSource> get() {
		return literal("gateway")
				.executes(PatPatClientGatewayCommand::status)
				.then(literal("status").executes(PatPatClientGatewayCommand::status))
				.then(literal("on").executes(context -> setEnabled(context, true)))
				.then(literal("off").executes(context -> setEnabled(context, false)))
				.then(literal("reconnect").executes(PatPatClientGatewayCommand::reconnect))
				.then(literal("set")
						// Greedy, because the other string arguments don't allow ':' without quotes
						.then(argument("address_and_password", StringArgumentType.greedyString())
								.executes(PatPatClientGatewayCommand::set)));
	}

	private static int status(CommandContext<FabricClientCommandSource> context) {
		Status status = PatPatClientGatewayManager.getStatus();
		ChatFormatting color = switch (status) {
			case CONNECTED, NOT_NEEDED -> ChatFormatting.GREEN;
			case CONNECTING, NOT_IN_MULTIPLAYER -> ChatFormatting.YELLOW;
			default -> ChatFormatting.RED;
		};
		context.sendMsg(CommandText.text("gateway.status." + status.name().toLowerCase(Locale.ROOT)).finish().withStyle(color));

		String problem = PatPatClientGatewayManager.getProblem();
		if (problem != null) {
			context.sendMsg(CommandText.goldenArgs("gateway.problem", problem).finish());
		}
		if (status == Status.CONNECTED) {
			List<GatewayPlayer> players = PatPatClientGatewayManager.getPlayers();
			String names = players.stream().map(GatewayPlayer::name).collect(Collectors.joining(", "));
			context.sendMsg(CommandText.goldenArgs("gateway.players", players.size(), names).finish());
		}
		return Command.SINGLE_SUCCESS;
	}

	private static int setEnabled(CommandContext<FabricClientCommandSource> context, boolean enabled) {
		PatPatClientConfig config = PatPatClientConfig.getInstance();
		config.getGatewayConfig().setEnabled(enabled);
		config.saveAsync();
		context.sendMsg(CommandText.text(enabled ? "gateway.on" : "gateway.off").finish()
				.withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED));
		return Command.SINGLE_SUCCESS;
	}

	private static int reconnect(CommandContext<FabricClientCommandSource> context) {
		PatPatClientGatewayManager.reconnect();
		return status(context);
	}

	private static int set(CommandContext<FabricClientCommandSource> context) {
		String[] arguments = StringArgumentType.getString(context, "address_and_password").strip().split("\\s+", 2);
		String address = arguments[0];
		if (!PatPatClientGatewayManager.isValidAddress(address)) {
			context.sendMsg(CommandText.goldenArgs("gateway.set.invalid", address).finish().withStyle(ChatFormatting.RED));
			return 0;
		}

		PatPatClientConfig config = PatPatClientConfig.getInstance();
		PatPatClientGatewayConfig gatewayConfig = config.getGatewayConfig();
		gatewayConfig.setAddress(address);
		gatewayConfig.setPassword(arguments.length > 1 ? arguments[1] : "");
		gatewayConfig.setEnabled(true);
		config.saveAsync();
		context.sendMsg(CommandText.goldenArgs("gateway.set.success", address).finish().withStyle(ChatFormatting.GREEN));
		PatPatClientGatewayManager.reconnect();
		return Command.SINGLE_SUCCESS;
	}

}
