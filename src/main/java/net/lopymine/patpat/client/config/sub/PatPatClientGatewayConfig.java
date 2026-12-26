package net.lopymine.patpat.client.config.sub;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.function.Supplier;
import lombok.*;
import net.lopymine.patpat.utils.CodecUtils;
import static net.lopymine.patpat.utils.CodecUtils.option;

@Getter
@Setter
@AllArgsConstructor
public class PatPatClientGatewayConfig {

	public static final Codec<PatPatClientGatewayConfig> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			option("enabled", true, Codec.BOOL, PatPatClientGatewayConfig::isEnabled),
			option("address", "", Codec.STRING, PatPatClientGatewayConfig::getAddress),
			option("password", "", Codec.STRING, PatPatClientGatewayConfig::getPassword)
	).apply(instance, PatPatClientGatewayConfig::new));

	private boolean enabled;
	private String address;
	private String password;

	public static Supplier<PatPatClientGatewayConfig> getNewInstance() {
		return () -> CodecUtils.parseNewInstanceHacky(CODEC);
	}

}
