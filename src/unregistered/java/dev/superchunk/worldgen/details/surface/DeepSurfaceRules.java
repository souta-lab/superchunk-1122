package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: transcribed from upstream dev.superchunk.worldgen.DeepSurfaceRules, then adapted to 1.12.2.
// 1.12.2 has NO surface-rule tree at all (the rule tree / context / generation context / random state /
// positional factory types were added in 1.18): the 1.12.2 surface pass is Biome.generateBiomeTerrain +
// ChunkGeneratorOverworld.replaceBiomeBlocks, which have no per-height rule tree to precompute a table from.
// The adaptation boundary is therefore the seam types in this package (...*1122): every 1.21-only type this
// file used is replaced by the seam carrying only the used face, and the analysis logic below (per-height
// precomputation, Gradient/Table/Interior, resolve()) is unchanged. No 1.21 minecraft import remains.
// REMAINING WIRING WORK (not done here): filling the seams with real 1.12.2 data -- a RuleSource1122 tree
// built from whatever replaces the 1.21 tree, RandomState1122/PositionalRandomFactory1122 impls over a
// 1.12.2 Random, GenerationContext1122/HeightAnchor1122 impls, and the accessor impls on the tree nodes;
// callers that still pass Object/null (MixinSurfaceDeepRules, MixinSurfaceSystemFast) cast to the seam
// types there. Determinable substitutions made earlier stand: BlockState -> IBlockState, the 1.21 registry
// key lookup -> Block.REGISTRY.getNameForObject, slf4j -> log4j. Java 17 records (Table/Gradient/
// GradientTest/Interior) stay downgraded to final classes. Two upstream identity mechanisms are carried
// by the seams instead of class names: the block/state rule identity by the BlockRuleSource1122 /
// StateRule1122 markers, and the above-preliminary-surface condition by the AbovePreliminarySurface1122
// singleton; the foreign-mixin scan list (CLASSES) is repointed at the seam type names. SurfaceRule1122
// matches the stand-in of the same shape in MixinSurfaceDeepRules (tryApply -> IBlockState).
// Dependencies from other batches, kept as upstream references (their own ports own them):
// dev.superchunk.MixinTargetScan (foreign-mixin/hook scan in analyze()), dev.superchunk.worldgen.CeilingDepth
// (Limits type on interior()), dev.superchunk.worldgen.FirstPositionalFloat in resolve().

import dev.superchunk.MixinTargetScan;
import dev.superchunk.worldgen.CeilingDepth;
import dev.superchunk.worldgen.FirstPositionalFloat;
import net.minecraft.util.ResourceLocation;
import net.minecraft.block.state.IBlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The surface rules' answer below the preliminary surface, worked out once per rule tree. {@code buildSurface} runs the
 * rules for every stone block of a column, down to the bottom of the world, and below the preliminary surface most
 * trees decide by height alone: vanilla's overworld rules are a bedrock gradient at the floor, the surface rules behind
 * {@code abovePreliminarySurface()}, and a deepslate gradient between y 0 and 8. So for each height this works out
 * what the tree returns there when {@code abovePreliminarySurface()} is false: nothing ({@link #NONE}), one block state,
 * a {@link Gradient} inside a vertical gradient's random band, or {@link #UNKNOWN} when it depends on anything else. The
 * conditions read are only that one and vertical gradients (and {@code not} of those); anything else is unknown. A
 * gradient's draw depends only on the block's position ({@link #resolve}). Where the answer is known,
 * {@code MixinSurfaceDeepRules} skips {@code updateY} and {@code tryApply} for the block and returns that answer.
 * Skipping {@code updateY} changes nothing the next block's rules can see: it sets every field they read, and the
 * conditions cached per height recompute because its counter moved on.
 *
 * <p><b>Away from floors and ceilings</b> ({@link #interior}). The Nether's tree, and those of cave-like datapack
 * dimensions, have no preliminary surface: their rules are gated by stone-depth checks ({@code ON_FLOOR},
 * {@code UNDER_FLOOR}, {@code UNDER_CEILING}), each of which is false for a block with more solid blocks above (or below)
 * it in its run than {@code 1 + offset}, plus the column's surface depth where the check adds it. A second table holds
 * the answers under the assumption that every stone-depth check is false, which is true for exactly those blocks:
 * with the checks gone, what they gate gives nothing, and the tree again decides by height (the Nether: bedrock
 * gradients at the floor and roof, netherrack between). {@code abovePreliminarySurface()} is not assumed there.
 *
 * <p>Off where another mod's mixin is on a rule class the answers stand for. Kill switch
 * {@code -Dsuperchunk.worldgen.deepSurfaceRules=false}; {@code .verify=true} runs the rules anyway and compares.
 */
public final class DeepSurfaceRules {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.deepSurfaceRules", "true"));
    public static final boolean VERIFY = Boolean.getBoolean("superchunk.worldgen.deepSurfaceRules.verify");

    /** The rules return null at this height. */
    public static final Object NONE = marker("NONE");
    /** The answer at this height depends on more than the height. */
    public static final Object UNKNOWN = marker("UNKNOWN");

    private static final Object FALSE = marker("FALSE");
    private static final Object TRUE = marker("TRUE");
    private static final Object MAYBE = marker("MAYBE");
    // nested gradients one answer may hold
    private static final int MAX_GRADIENTS = 8;
    private static final boolean FIRST_FLOAT = Boolean.parseBoolean(
            System.getProperty("superchunk.worldgen.surfaceGradientRandom", "true"));

    // 1122-ADAPT: upstream listed the 1.21 rule/condition class names for the foreign-mixin scan; the seam
    // has no 1.21 classes, so the list is repointed at the seam type names (wiring impls add their own).
    /** The rule and condition classes the answers stand for. */
    private static final String[] CLASSES = {
            RuleSource1122.class.getName(), SurfaceRule1122.class.getName(), BlockRuleSource1122.class.getName(),
            StateRule1122.class.getName(), ConditionSource1122.class.getName(), AbovePreliminarySurface1122.class.getName(),
            SurfaceContext1122.class.getName(), SurfaceSequenceSourceAccess1122.class.getName(),
            SurfaceTestRuleSourceAccess1122.class.getName(), SurfaceNotSourceAccess1122.class.getName(),
            SurfaceStoneDepthAccess1122.class.getName(), SurfaceYConditionAccess1122.class.getName(),
            SurfaceGradientSourceAccess1122.class.getName()};

    private static final AtomicLong CHECKED = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();
    private static final org.apache.logging.log4j.Logger LOGGER = org.apache.logging.log4j.LogManager.getLogger("SuperChunk-Surface");

    private DeepSurfaceRules() {
    }

    private static Object marker(String name) {
        return new Object() {
            @Override
            public String toString() {
                return name;
            }
        };
    }

    /** Implemented on {@code SurfaceContext1122} by {@code MixinSurfaceContextDeep}: one chunk's table and state. */
    public interface ContextState {
        /** This chunk's {@link Table}, {@code null} until looked up. */
        Table superchunk$deepTable();

        void superchunk$setDeepTable(Table table);

        /** This chunk's gradient random factories, set with the table. */
        Randoms superchunk$deepRandoms();

        void superchunk$setDeepRandoms(Randoms randoms);

        /** The height whose {@code updateY} was skipped and whose {@code tryApply} returns the table's answer. */
        int superchunk$skippedY();

        void superchunk$setSkippedY(int y);
    }

    /**
     * The answers per height from {@code minY} ({@code null} answers: the shortcut is off for this tree).
     * {@code minUnknown} is the lowest height whose answer is unknown ({@code Integer.MAX_VALUE} if none), and
     * {@code states} every block state an answer can give.
     */
    // 1122-ADAPT: upstream Table is a Java 17 record; downgraded to a final class (public final fields plus
    // record-style accessor methods, since callers in this batch use table.answers()/states()/minUnknown()).
    public static final class Table {
        public final RuleSource1122 rules;
        public final int minY;
        public final int depth;
        public final Object[] answers;
        public final int minUnknown;
        public final IBlockState[] states;

        public Table(RuleSource1122 rules, int minY, int depth, Object[] answers, int minUnknown, IBlockState[] states) {
            this.rules = rules;
            this.minY = minY;
            this.depth = depth;
            this.answers = answers;
            this.minUnknown = minUnknown;
            this.states = states;
        }

        public RuleSource1122 rules() { return this.rules; }
        public int minY() { return this.minY; }
        public int depth() { return this.depth; }
        public Object[] answers() { return this.answers; }
        public int minUnknown() { return this.minUnknown; }
        public IBlockState[] states() { return this.states; }
        /** The known answer at {@code y} ({@link #NONE}, a block state or a {@link Gradient}), or {@link #UNKNOWN}. */
        public Object at(int y) {
            int i = y - this.minY;
            return this.answers != null && i >= 0 && i < this.answers.length ? this.answers[i] : UNKNOWN;
        }
    }

    /**
     * Inside a vertical gradient's random band: {@code ifTrue} where {@code VerticalGradientCondition} holds for the block,
     * else {@code ifFalse} (each {@link #NONE}, a block state or another gradient).
     */
    // 1122-ADAPT: upstream Gradient is a Java 17 record; downgraded to a final class (fields accessed directly upstream).
    public static final class Gradient {
        public final ResourceLocation randomName;
        public final int trueAtAndBelow;
        public final int falseAtAndAbove;
        public final Object ifTrue;
        public final Object ifFalse;

        public Gradient(ResourceLocation randomName, int trueAtAndBelow, int falseAtAndAbove, Object ifTrue, Object ifFalse) {
            this.randomName = randomName;
            this.trueAtAndBelow = trueAtAndBelow;
            this.falseAtAndAbove = falseAtAndAbove;
            this.ifTrue = ifTrue;
            this.ifFalse = ifFalse;
        }
    }

    // a gradient condition inside its band, or not of one
    // 1122-ADAPT: upstream GradientTest is a private Java 17 record; downgraded to a final class.
    private static final class GradientTest {
        final ResourceLocation randomName;
        final int trueAtAndBelow;
        final int falseAtAndAbove;
        final boolean negated;

        GradientTest(ResourceLocation randomName, int trueAtAndBelow, int falseAtAndAbove, boolean negated) {
            this.randomName = randomName;
            this.trueAtAndBelow = trueAtAndBelow;
            this.falseAtAndAbove = falseAtAndAbove;
            this.negated = negated;
        }
    }

    /** One chunk's gradient random factories ({@code RandomState1122.getOrCreateRandomFactory}, looked up once per name). */
    public static final class Randoms {
        private final RandomState1122 randomState;
        private ResourceLocation name;
        private PositionalRandomFactory1122 factory;

        public Randoms(RandomState1122 randomState) {
            this.randomState = randomState;
        }

        PositionalRandomFactory1122 factory(ResourceLocation name) {
            if (!name.equals(this.name)) {
                this.factory = this.randomState.getOrCreateRandomFactory(name);
                this.name = name;
            }
            return this.factory;
        }
    }

    /**
     * A known answer for the block at x, y, z: {@link #NONE} or a block state. A gradient draws what
     * {@code VerticalGradientCondition.compute} draws there.
     */
    public static Object resolve(Object answer, int x, int y, int z, Randoms randoms) {
        while (answer instanceof Gradient) { Gradient g = (Gradient) answer;
            // MixinSurfaceGradientRandom's test: vanilla's, without allocating the random source it draws one float from
            boolean holds = FirstPositionalFloat.testGradient(randoms.factory(g.randomName), x, y, z, g.trueAtAndBelow,
                    g.falseAtAndAbove, FIRST_FLOAT);
            answer = holds ? g.ifTrue : g.ifFalse;
        }
        return answer;
    }

    /** True if {@code answer} gives a block state wherever it is resolved (no {@link #NONE} in any branch). */
    public static boolean alwaysState(Object answer) {
        return answer instanceof Gradient ? alwaysState(((Gradient) answer).ifTrue) && alwaysState(((Gradient) answer).ifFalse) : answer instanceof IBlockState; // 1122-ADAPT: Java 17 pattern instanceof -> cast (Java 8 toolchain)
    }

    /**
     * One tree's answers for blocks no stone-depth check can reach. {@code fixedFloor} is the largest {@code 1 + offset}
     * of its floor checks that do not add the surface depth, {@code withSurfaceFloor} of those that do
     * ({@code Integer.MIN_VALUE} where there are none); the ceiling checks' limits are {@link CeilingDepth.Limits}.
     * {@code table} is null when the shortcut is off for the tree.
     */
    // 1122-ADAPT: upstream Interior is a Java 17 record; downgraded to a final class (public final fields plus
    // accessor methods -- callers use interior.table()).
    public static final class Interior {
        public final RuleSource1122 rules;
        public final int minY;
        public final int depth;
        public final Table table;
        public final int fixedFloor;
        public final int withSurfaceFloor;

        public Interior(RuleSource1122 rules, int minY, int depth, Table table, int fixedFloor, int withSurfaceFloor) {
            this.rules = rules;
            this.minY = minY;
            this.depth = depth;
            this.table = table;
            this.fixedFloor = fixedFloor;
            this.withSurfaceFloor = withSurfaceFloor;
        }

        public RuleSource1122 rules() { return this.rules; }
        public int minY() { return this.minY; }
        public int depth() { return this.depth; }
        public Table table() { return this.table; }
        public int fixedFloor() { return this.fixedFloor; }
        public int withSurfaceFloor() { return this.withSurfaceFloor; }
        /** A block with more solid blocks from its run's top down to it than this is past every floor check of the column. */
        public int floorLimit(int surfaceDepth) {
            return Math.max(this.fixedFloor,
                    this.withSurfaceFloor == Integer.MIN_VALUE ? Integer.MIN_VALUE : this.withSurfaceFloor + surfaceDepth);
        }
    }

    private static final ThreadLocal<Interior[]> RECENT_INTERIOR = ThreadLocal.withInitial(() -> new Interior[4]);

    /**
     * The {@link Interior} of {@code rules}, or {@code null}: the tree has a rule or condition type {@link CeilingDepth}
     * does not know ({@code ceiling} is null), a stone-depth check whose limit depends on the secondary surface noise,
     * or no height whose answer is known.
     */
    public static Interior interior(RuleSource1122 rules, GenerationContext1122 generation, SurfaceContext1122 context,
                                    CeilingDepth.Limits ceiling) {
        if (ceiling == null || !INTERIOR_ENABLED) {
            return null;
        }
        int minY = generation.getMinGenY();
        int depth = generation.getGenDepth();
        Interior[] recent = RECENT_INTERIOR.get();
        for (Interior interior : recent) {
            if (interior != null && interior.rules == rules && interior.minY == minY && interior.depth == depth) {
                return interior.table == null ? null : interior;
            }
        }
        int[] limits = {Integer.MIN_VALUE, Integer.MIN_VALUE};
        Table table = null;
        if (floorLimits(rules, limits, 0)) {
            Object[] answers = analyze(rules, generation, context, minY, depth, true);
            if (answers != null) {
                int minUnknown = Integer.MAX_VALUE;
                List<IBlockState> states = new ArrayList<>();
                for (int i = 0; i < depth; i++) {
                    if (answers[i] == UNKNOWN) {
                        minUnknown = Math.min(minUnknown, minY + i);
                    }
                    collectStates(answers[i], states);
                }
                table = new Table(rules, minY, depth, answers, minUnknown, states.toArray(new IBlockState[0]));
            }
        }
        Interior interior = new Interior(rules, minY, depth, table, limits[0], limits[1]);
        System.arraycopy(recent, 0, recent, 1, recent.length - 1);
        recent[0] = interior;
        return table == null ? null : interior;
    }

    /** Collects the floor checks' limits; false if a stone-depth check's limit depends on the secondary surface noise. */
    private static boolean floorLimits(Object node, int[] limits, int depth) {
        if (depth > 256 || node == null) {
            return false;
        }
        if (node instanceof SurfaceSequenceSourceAccess1122) { SurfaceSequenceSourceAccess1122 sequence = (SurfaceSequenceSourceAccess1122) node;
            for (RuleSource1122 child : sequence.superchunk$sequence()) {
                if (!floorLimits(child, limits, depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        if (node instanceof SurfaceTestRuleSourceAccess1122) { SurfaceTestRuleSourceAccess1122 test = (SurfaceTestRuleSourceAccess1122) node;
            return floorLimits(test.superchunk$ifTrue(), limits, depth + 1) && floorLimits(test.superchunk$thenRun(), limits, depth + 1);
        }
        if (node instanceof SurfaceNotSourceAccess1122) { SurfaceNotSourceAccess1122 not = (SurfaceNotSourceAccess1122) node;
            return floorLimits(not.superchunk$target(), limits, depth + 1);
        }
        if (node instanceof SurfaceStoneDepthAccess1122) { SurfaceStoneDepthAccess1122 check = (SurfaceStoneDepthAccess1122) node;
            if (check.superchunk$secondaryDepthRange() != 0) {
                return false;
            }
            if (check.superchunk$surfaceType() == CaveSurface1122.FLOOR) {
                int i = check.superchunk$addSurfaceDepth() ? 1 : 0;
                limits[i] = Math.max(limits[i], 1 + check.superchunk$offset());
            }
        }
        return true; // every other node is a leaf CeilingDepth already vouched for
    }

    private static final boolean INTERIOR_ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.interiorSurfaceRules", "true"));

    // the last few trees this thread worked out
    private static final ThreadLocal<Table[]> RECENT = ThreadLocal.withInitial(() -> new Table[4]);

    /** The table for {@code rules} in this dimension; {@code context} is the chunk's rule context. */
    public static Table table(RuleSource1122 rules, GenerationContext1122 generation, SurfaceContext1122 context) {
        int minY = generation.getMinGenY();
        int depth = generation.getGenDepth();
        Table[] recent = RECENT.get();
        for (Table table : recent) {
            if (table != null && table.rules == rules && table.minY == minY && table.depth == depth) {
                return table;
            }
        }
        Object[] answers = analyze(rules, generation, context, minY, depth, false);
        int minUnknown = Integer.MAX_VALUE;
        List<IBlockState> states = new ArrayList<>();
        for (int i = 0; answers != null && i < depth; i++) {
            if (answers[i] == UNKNOWN) {
                minUnknown = Math.min(minUnknown, minY + i);
            }
            collectStates(answers[i], states);
        }
        Table table = new Table(rules, minY, depth, answers, minUnknown, states.toArray(new IBlockState[0]));
        System.arraycopy(recent, 0, recent, 1, recent.length - 1);
        recent[0] = table;
        return table;
    }

    private static Object[] analyze(RuleSource1122 rules, GenerationContext1122 generation, SurfaceContext1122 context,
                                    int minY, int depth, boolean interior) {
        // a class not scanned was never loaded, so it is not in the tree (the bound rules exist before the first block)
        String foreign = MixinTargetScan.foreignMixinIfLoaded(CLASSES);
        if (foreign == null) {
            // 1122-ADAPT: hook names repointed at the seam context / surface-build simple name (see header CLASSES note).
            foreign = MixinTargetScan.foreignHook(SurfaceContext1122.class.getName() + "#updateY",
                    SurfaceContext1122.class.getName() + "#getMinSurfaceLevel", "SurfaceSystem#buildSurface");
        }
        if (foreign != null) {
            if (LOGGED.add(System.identityHashCode(rules) * 31 + (interior ? 3 : 2))) {
                LOGGER.info("[SuperChunk] The deep surface-rule shortcut stands down: {} also changes the surface rules.", foreign);
            }
            return null;
        }
        Object[] answers = new Object[depth];
        boolean any = false;
        for (int i = 0; i < depth; i++) {
            answers[i] = rule(rules, minY + i, generation, context, 0, interior);
            any |= answers[i] != UNKNOWN;
        }
        if (any && LOGGED.add(System.identityHashCode(rules) * 31 + (interior ? 1 : 0))) {
            LOGGER.info("[SuperChunk] Surface rules {}, by height: {}",
                    interior ? "away from any floor or ceiling" : "below the preliminary surface", describe(answers, minY));
        }
        return any ? answers : null;
    }

    private static final java.util.Set<Integer> LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void collectStates(Object answer, List<IBlockState> states) {
        if (answer instanceof Gradient) { Gradient g = (Gradient) answer;
            collectStates(g.ifTrue, states);
            collectStates(g.ifFalse, states);
        } else if (answer instanceof IBlockState state && !states.contains(state)) {
            states.add(state);
        }
    }

    /** {@code "-64..-60 unknown, -59..0 minecraft:deepslate, ..."}. */
    private static String describe(Object[] answers, int minY) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < answers.length; ) {
            int j = i;
            while (j + 1 < answers.length && java.util.Objects.equals(answers[j + 1], answers[i])) {
                j++;
            }
            String name = name(answers[i]);
            out.append(out.isEmpty() ? "" : ", ").append(minY + i).append("..").append(minY + j).append(' ').append(name);
            i = j + 1;
        }
        return out.toString();
    }

    private static String name(Object answer) {
        if (answer instanceof Gradient) { Gradient g = (Gradient) answer;
            return g.randomName + " ? " + name(g.ifTrue) + " : " + name(g.ifFalse);
        }
        return answer instanceof IBlockState state
                ? String.valueOf(net.minecraft.block.Block.REGISTRY.getNameForObject(state.getBlock())) // 1122-ADAPT: BuiltInRegistries.BLOCK.getKey -> Block.REGISTRY.getNameForObject (String.valueOf: 1.12.2 registry returns ResourceLocation)
                : answer == NONE ? "nothing" : "unknown";
    }

    private static Object rule(RuleSource1122 source, int y, GenerationContext1122 generation, SurfaceContext1122 context,
                               int depth, boolean interior) {
        if (depth > 64) {
            return UNKNOWN;
        }
        if (source instanceof SurfaceSequenceSourceAccess1122) { SurfaceSequenceSourceAccess1122 sequence = (SurfaceSequenceSourceAccess1122) source;
            // the first child that does not return null: children up to the first that always answers, folded from the end
            List<Object> answers = new ArrayList<>();
            for (RuleSource1122 child : sequence.superchunk$sequence()) {
                Object answer = rule(child, y, generation, context, depth + 1, interior);
                answers.add(answer);
                if (answer == UNKNOWN || answer instanceof IBlockState) {
                    break;
                }
            }
            Object rest = NONE;
            for (int i = answers.size() - 1; i >= 0 && rest != UNKNOWN; i--) {
                rest = then(answers.get(i), rest, 0);
            }
            return rest;
        }
        if (source instanceof SurfaceTestRuleSourceAccess1122) { SurfaceTestRuleSourceAccess1122 test = (SurfaceTestRuleSourceAccess1122) source;
            Object condition = condition(test.superchunk$ifTrue(), y, generation, depth + 1, interior);
            if (condition == FALSE) {
                return NONE;
            }
            Object then = rule(test.superchunk$thenRun(), y, generation, context, depth + 1, interior);
            if (condition == TRUE || then == NONE || then == UNKNOWN) {
                return then;
            }
            if (condition instanceof GradientTest) { GradientTest g = (GradientTest) condition;
                return gradient(g, g.negated ? NONE : then, g.negated ? then : NONE);
            }
            return UNKNOWN;
        }
        // 1122-ADAPT: upstream identified the block/state rule classes by name; the seam markers carry the identity.
        if (source instanceof BlockRuleSource1122) {
            // apply returns the source's own StateRule, whose tryApply returns its state for any position
            SurfaceRule1122 bound = source.apply(context);
            if (bound instanceof StateRule1122) {
                IBlockState state = bound.tryApply(0, y, 0);
                return state != null ? state : NONE;
            }
        }
        return UNKNOWN;
    }

    /** {@code answer}, and where it gives nothing, {@code rest}: a sequence's child followed by the children after it. */
    private static Object then(Object answer, Object rest, int nested) {
        if (answer == NONE) {
            return rest;
        }
        if (answer instanceof Gradient) { Gradient g = (Gradient) answer;
            if (nested > MAX_GRADIENTS) {
                return UNKNOWN;
            }
            return gradient(new GradientTest(g.randomName, g.trueAtAndBelow, g.falseAtAndAbove, false),
                    then(g.ifTrue, rest, nested + 1), then(g.ifFalse, rest, nested + 1));
        }
        return answer; // a block state, or unknown
    }

    private static Object gradient(GradientTest test, Object ifTrue, Object ifFalse) {
        if (ifTrue == UNKNOWN || ifFalse == UNKNOWN) {
            return UNKNOWN;
        }
        if (ifTrue.equals(ifFalse)) {
            return ifTrue;
        }
        return new Gradient(test.randomName, test.trueAtAndBelow, test.falseAtAndAbove, ifTrue, ifFalse);
    }

    /** {@link #TRUE}, {@link #FALSE}, {@link #MAYBE} or a {@link GradientTest}. */
    private static Object condition(ConditionSource1122 source, int y, GenerationContext1122 generation, int depth,
                                    boolean interior) {
        if (depth > 64) {
            return MAYBE;
        }
        if (source == AbovePreliminarySurface1122.INSTANCE) { // 1122-ADAPT: seam singleton for the upstream static condition
            // the deep table is only used below the preliminary surface; the interior one anywhere
            return interior ? MAYBE : FALSE;
        }
        if (source instanceof SurfaceStoneDepthAccess1122) {
            // the interior table is only used for blocks past every stone-depth check's limit
            return interior ? FALSE : MAYBE;
        }
        if (source instanceof SurfaceYConditionAccess1122) { SurfaceYConditionAccess1122 height = (SurfaceYConditionAccess1122) source;
            if (height.superchunk$surfaceDepthMultiplier() == 0 && !height.superchunk$addStoneDepth()) {
                // YCondition.compute with nothing added on either side: blockY >= anchor
                return y >= height.superchunk$anchor().resolveY(generation) ? TRUE : FALSE;
            }
        }
        if (source instanceof SurfaceNotSourceAccess1122) { SurfaceNotSourceAccess1122 not = (SurfaceNotSourceAccess1122) source;
            Object target = condition(not.superchunk$target(), y, generation, depth + 1, interior);
            if (target instanceof GradientTest) { GradientTest g = (GradientTest) target;
                return new GradientTest(g.randomName, g.trueAtAndBelow, g.falseAtAndAbove, !g.negated);
            }
            return target == TRUE ? FALSE : target == FALSE ? TRUE : MAYBE;
        }
        if (source instanceof SurfaceGradientSourceAccess1122) { SurfaceGradientSourceAccess1122 gradient = (SurfaceGradientSourceAccess1122) source;
            // VerticalGradientCondition.compute: true at and below, false at and above, a random draw between
            int trueAtAndBelow = gradient.superchunk$trueAtAndBelow().resolveY(generation);
            int falseAtAndAbove = gradient.superchunk$falseAtAndAbove().resolveY(generation);
            return y <= trueAtAndBelow ? TRUE : y >= falseAtAndAbove ? FALSE
                    : new GradientTest(gradient.superchunk$randomName(), trueAtAndBelow, falseAtAndAbove, false);
        }
        return MAYBE;
    }

    /** {@code answer} is the resolved one ({@link #NONE} or a block state). */
    public static void verify(int x, int y, int z, Object answer, IBlockState vanilla) {
        CHECKED.incrementAndGet();
        if ((answer == NONE ? null : answer) != vanilla && MISMATCHES.incrementAndGet() <= 20) {
            LOGGER.warn("[deep-surface-rules] VERIFY MISMATCH at {},{},{}: table {} vanilla {}", x, y, z, answer, vanilla);
        }
    }

    public static void report() {
        if (VERIFY) {
            long m = MISMATCHES.get();
            LOGGER.info("[deep-surface-rules] VERIFY: checked={} MISMATCHES={} -> {}", CHECKED.get(), m, m == 0 ? "PASS" : "FAIL");
        }
    }
}
