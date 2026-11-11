package dev.skinset.net;

import dev.skinset.protocol.Protocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** One frame of the "skinset:look" channel (see {@link dev.skinset.protocol.Frames}); the same payload goes both ways. */
public record LookPayload(byte[] frame) implements CustomPacketPayload {
	public static final Type<LookPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Protocol.NAMESPACE, Protocol.PATH));

	public static final StreamCodec<FriendlyByteBuf, LookPayload> CODEC = CustomPacketPayload.codec(
			(payload, buf) -> buf.writeBytes(payload.frame),
			buf -> {
				int size = buf.readableBytes();
				if (size > Protocol.MAX_FRAME + 16) {
					buf.skipBytes(size);
					return new LookPayload(new byte[0]); // too large: the receiver's decoder rejects an empty frame
				}
				byte[] frame = new byte[size];
				buf.readBytes(frame);
				return new LookPayload(frame);
			});

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
