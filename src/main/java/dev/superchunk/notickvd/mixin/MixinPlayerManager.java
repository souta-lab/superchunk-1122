package dev.superchunk.notickvd.mixin;

import net.minecraft.server.management.PlayerList;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinPlayerManager}
 * (an empty marker mixin on the player list; upstream 1.21 target was
 * {@code PlayerList} as well).
 */
@Mixin(PlayerList.class)
public class MixinPlayerManager {
}
