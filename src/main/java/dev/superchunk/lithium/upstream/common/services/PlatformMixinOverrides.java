package dev.superchunk.lithium.upstream.common.services;

import dev.superchunk.lithium.upstream.common.config.Option;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public interface PlatformMixinOverrides {
    PlatformMixinOverrides INSTANCE = Services.load(PlatformMixinOverrides.class);

    static PlatformMixinOverrides getInstance() {
        return INSTANCE;
    }

    void applyLithiumCompat(Map<String, Option> options);

    List<MixinOverride> applyModOverrides();

    final class MixinOverride {
        private final String modId;
        private final String option;
        private final boolean enabled;

        public MixinOverride(String modId, String option, boolean enabled) {
            this.modId = modId;
            this.option = option;
            this.enabled = enabled;
        }

        public String modId() {
            return this.modId;
        }

        public String option() {
            return this.option;
        }

        public boolean enabled() {
            return this.enabled;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (o == null || this.getClass() != o.getClass()) {
                return false;
            }
            MixinOverride that = (MixinOverride) o;
            return this.enabled == that.enabled
                    && Objects.equals(this.modId, that.modId)
                    && Objects.equals(this.option, that.option);
        }

        @Override
        public int hashCode() {
            return Objects.hash(this.modId, this.option, this.enabled);
        }

        @Override
        public String toString() {
            return "MixinOverride[modId=" + this.modId + ", option=" + this.option + ", enabled=" + this.enabled + "]";
        }
    }
}
