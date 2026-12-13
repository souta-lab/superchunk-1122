package dev.superchunk.clientlink;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.PacketBuffer;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;

/**
 * The two optional play messages of the client link. Optional on both ends: a client without the
 * SuperChunk Client mod never sends the first, and a server without SuperChunk never registers
 * the channel. Wire format (protocol 1), all var-ints — identical layout to upstream 1.21.1.
 * Hello, client to server: protocol, most chunks per tick the client will ask for, flags.
 * Grant, server to client: protocol, chunks per tick granted, most chunks kept in flight, flags.
 *
 * <p>// PORT-NOTE: upstream uses NeoForge CustomPacketPayload records with StreamCodecs on
 * resource-location ids ({@code superchunk:clientlink_hello} / {@code superchunk:clientlink_grant});
 * Forge 1.12.2 has only SimpleNetworkWrapper discriminators, so the records become IMessage
 * classes (same field order, same var-int encoding) and the ids become discriminator bytes
 * 0/1 on the {@code superchunk:clientlink} channel (see ClientLinkNetwork). The SuperChunk
 * Client mod for 1.12.2 must register the same two discriminators with the same layout when
 * SuperChunk is not installed next to it.
 */
public final class ClientLinkPayloads {
    private ClientLinkPayloads() {
    }

    /** Client -> server hello. Discriminator 0 on the clientlink channel. */
    public static final class Hello implements IMessage {
        public int protocol;
        public int maxChunksPerTick;
        public int flags;

        public Hello() {
        }

        public Hello(int protocol, int maxChunksPerTick, int flags) {
            this.protocol = protocol;
            this.maxChunksPerTick = maxChunksPerTick;
            this.flags = flags;
        }

        public int protocol() { return this.protocol; }
        public int maxChunksPerTick() { return this.maxChunksPerTick; }
        public int flags() { return this.flags; }

        @Override
        public void fromBytes(ByteBuf rawBuf) {
            PacketBuffer buf = new PacketBuffer(rawBuf);
            this.protocol = buf.readVarInt();
            this.maxChunksPerTick = buf.readVarInt();
            this.flags = buf.readVarInt();
        }

        @Override
        public void toBytes(ByteBuf rawBuf) {
            PacketBuffer buf = new PacketBuffer(rawBuf);
            buf.writeVarInt(this.protocol);
            buf.writeVarInt(this.maxChunksPerTick);
            buf.writeVarInt(this.flags);
        }
    }

    /** Server -> client grant. Discriminator 1 on the clientlink channel. */
    public static final class Grant implements IMessage {
        public int protocol;
        public int chunksPerTick;
        public int maxInFlightChunks;
        public int flags;

        public Grant() {
        }

        public Grant(int protocol, int chunksPerTick, int maxInFlightChunks, int flags) {
            this.protocol = protocol;
            this.chunksPerTick = chunksPerTick;
            this.maxInFlightChunks = maxInFlightChunks;
            this.flags = flags;
        }

        public int protocol() { return this.protocol; }
        public int chunksPerTick() { return this.chunksPerTick; }
        public int maxInFlightChunks() { return this.maxInFlightChunks; }
        public int flags() { return this.flags; }

        @Override
        public void fromBytes(ByteBuf rawBuf) {
            PacketBuffer buf = new PacketBuffer(rawBuf);
            this.protocol = buf.readVarInt();
            this.chunksPerTick = buf.readVarInt();
            this.maxInFlightChunks = buf.readVarInt();
            this.flags = buf.readVarInt();
        }

        @Override
        public void toBytes(ByteBuf rawBuf) {
            PacketBuffer buf = new PacketBuffer(rawBuf);
            buf.writeVarInt(this.protocol);
            buf.writeVarInt(this.chunksPerTick);
            buf.writeVarInt(this.maxInFlightChunks);
            buf.writeVarInt(this.flags);
        }
    }
}
