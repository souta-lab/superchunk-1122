package dev.superchunk.worldgen.detailsimpl.flat;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Array-backed replica of vanilla {@code Climate.RTree}'s nearest-biome search.
 *
 * <p><b>Why.</b> JFR puts {@code Climate.RTree} at 6.6% of worldgen worker CPU in CPU mode and
 * 10.1% with the GPU offload, and every call also allocates the {@code long[7]} from
 * {@code TargetPoint.toParameterArray()} (4.35 GB sampled over a 37k-chunk pregen). Vanilla walks
 * {@code Node -> Parameter[] -> Parameter} for each of 7 dimensions of every node it tests; here
 * each node's 14 bounds sit contiguously in one {@code int[]} and each subtree's children are
 * numbered consecutively, so testing a child list is a linear scan.
 *
 * <p><b>Why identical.</b> The traversal is the vanilla recursion: children in the same order, the
 * same strict {@code best > distance} tests, and the same warm start. The warm start is not
 * replicated but shared: this class reads and writes the tree's own {@code lastResult}
 * {@code ThreadLocal}, so interleaving with vanilla searches (a custom distance metric, a
 * subclass that falls back) sees exactly the state vanilla would. Two arithmetic changes, both
 * exact:
 * <ul>
 *   <li>Bounds are stored as {@code int} only when every one fits in +/-2^28 (vanilla's are
 *       quantized floats in [-2, 2], i.e. +/-20,000); otherwise the index is not built.</li>
 *   <li>A distance stops accumulating once it reaches the current best, because the caller only
 *       acts when {@code best > distance}. That needs the partial sums to be monotone, which
 *       holds when targets also fit in +/-2^28: each squared term is then below 2^58 and seven
 *       of them cannot overflow. Targets outside that range take the vanilla search.</li>
 * </ul>
 * Summing a node's squared terms in any order yields the same {@code long}, and the parent's
 * recomputation of a returned leaf's distance ({@code metric.distance(leaf1, values)}) is
 * reproduced, so every comparison sees the value vanilla computes.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code Climate} (no {@code TargetPoint},
 * {@code Parameter}, {@code ParameterList} or {@code RTree}): biome selection is the GenLayer
 * stack (<i>GenLayerBiome</i> over <i>GenLayerZoom</i> etc.) producing a biome id per (x, z).
 * The flat-array search engine below (bounds/first/count, {@code searchSub}, {@code distance},
 * {@code term}, the +/-2^28 exactness gate) is transcribed unchanged in algorithm and comments;
 * only its inputs/outputs are re-expressed: a target is now six {@code long} climate parameters
 * (temperature, humidity, continentalness, erosion, depth, weirdness — the 1.21 parameter order,
 * kept so a future GenLayer-side bridge can feed it), searched via {@link #search(long[])} /
 * {@code search(t0..t5)}, and {@link #buildTree} refuses any tree that is not exactly the
 * reflective 1.21 shape (which cannot exist in 1.12.2), while {@link #buildFromFlat} builds the
 * same index natively from explicit bounds/leaves/values for a GenLayer-style caller.
 * 1122-ADAPT: not uniquely determinable from upstream whether a GenLayer stack should be indexed
 * through the reflective RTree path or the native flat path — the native path is provided and the
 * reflective path is preserved-but-refusing, rather than inventing a mapping.
 */
// 1122-ADAPT: slf4j -> log4j; Java 17 (pattern-matching instanceof, records accessors such as
// target.temperature()) -> Java 8 casts / long[] targets. The search arithmetic is verbatim.
public final class FlatClimateIndex {

    /** Bounds and targets within +/-2^28 keep seven squared differences below 2^61. */
    private static final int LIMIT = 1 << 28;
    private static final int STRIDE = 14;

    private static final String RTREE = "net.minecraft.world.level.biome.Climate$RTree";
    private static final String NODE = RTREE + "$Node";
    private static final String SUBTREE = RTREE + "$SubTree";
    private static final String LEAF = RTREE + "$Leaf";

    /** Leaves carry their index here in production (a mixin adds it); tests use the identity map. */
    public interface LeafSlot {
        int superchunk$flatIndex();

        void superchunk$setFlatIndex(int index);
    }

    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-ClimateSearch");
    private static final AtomicLong VERIFIED = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();

    /** Verify mode: one flat answer compared with vanilla's from the same warm start. */
    // 1122-ADAPT: upstream took (Climate.TargetPoint, Object flat, Object vanilla, boolean);
    // the target is now a long[6] (see class notes).
    public static void recordVerify(long[] target, Object flat, Object vanilla, boolean sameLeaf) {
        long checked = VERIFIED.incrementAndGet();
        if (flat != vanilla || !sameLeaf) {
            if (MISMATCHES.incrementAndGet() <= 20) {
                LOGGER.error("[flat-climate] VERIFY MISMATCH at {}: flat={} vanilla={} sameLeaf={}",
                        java.util.Arrays.toString(target), flat, vanilla, sameLeaf);
            }
        }
        if ((checked & ((1L << 22) - 1)) == 0) {
            LOGGER.info("[flat-climate] verify: checked={} mismatches={}", checked, MISMATCHES.get());
        }
    }

    /** Verify-mode summary; zero mismatches over a pregen is the gate. */
    public static void reportVerify() {
        long m = MISMATCHES.get();
        LOGGER.info("[flat-climate] VERIFY: checked={} MISMATCHES={} -> {}", VERIFIED.get(), m, m == 0 ? "PASS" : "FAIL");
    }

    private final int[] bounds;
    /** First child's node index, or -1 for a leaf. Children of a subtree are consecutive. */
    private final int[] first;
    private final int[] count;
    private final Object[] leaf;
    private final Object[] value;
    private final ThreadLocal<Object> lastResult;
    private final IdentityHashMap<Object, Integer> leafIndex;

    private FlatClimateIndex(int[] bounds, int[] first, int[] count, Object[] leaf, Object[] value,
                             ThreadLocal<Object> lastResult, IdentityHashMap<Object, Integer> leafIndex) {
        this.bounds = bounds;
        this.first = first;
        this.count = count;
        this.leaf = leaf;
        this.value = value;
        this.lastResult = lastResult;
        this.leafIndex = leafIndex;
    }

    /**
     * The value vanilla's {@code RTree.search(target, Node::distance)} returns, or {@code null}
     * when the target is outside the exact range; the caller then runs vanilla's search.
     * A tree never stores a null value in a reachable leaf used here: {@link #build} refuses one.
     * 1122-ADAPT: upstream signature {@code search(Climate.TargetPoint)} unpacked the record's
     * six accessors; here the six quantized parameters arrive as {@code long[6]} in upstream order
     * (temperature, humidity, continentalness, erosion, depth, weirdness; the seventh offset
     * coordinate of {@code toParameterArray()} was always 0 and stays 0 in {@link #distance}).
     */
    public Object search(long[] target) {
        if (target == null || target.length != 6) {
            return null;
        }
        return search(target[0], target[1], target[2], target[3], target[4], target[5]);
    }

    public Object search(long l0, long l1, long l2, long l3, long l4, long l5) {
        if (!fits(l0) || !fits(l1) || !fits(l2) || !fits(l3) || !fits(l4) || !fits(l5)) {
            return null;
        }
        int t0 = (int) l0, t1 = (int) l1, t2 = (int) l2, t3 = (int) l3, t4 = (int) l4, t5 = (int) l5;
        ThreadLocal<Object> last = this.lastResult;
        Object warmLeaf = last.get();
        int best;
        if (this.first[0] < 0) {
            best = 0; // the root is the only leaf; vanilla's Leaf.search returns itself
        } else {
            long bestDist;
            if (warmLeaf == null) {
                best = -1;
                bestDist = Long.MAX_VALUE;
            } else {
                best = indexOf(warmLeaf);
                if (best < 0) {
                    return null; // not one of this tree's leaves: let vanilla decide
                }
                bestDist = distance(best, Long.MAX_VALUE, t0, t1, t2, t3, t4, t5);
            }
            best = searchSub(0, best, bestDist, t0, t1, t2, t3, t4, t5);
        }
        Object result = this.leaf[best];
        if (result != warmLeaf) {
            last.set(result);
        }
        return this.value[best];
    }

    /** The calling thread's warm-start leaf: vanilla's {@code lastResult} for this tree. */
    public Object warmStart() {
        return this.lastResult.get();
    }

    public void setWarmStart(Object leafObject) {
        this.lastResult.set(leafObject);
    }

    private int searchSub(int node, int best, long bestDist, int t0, int t1, int t2, int t3, int t4, int t5) {
        final int[] first = this.first;
        int c = first[node];
        final int end = c + this.count[node];
        for (; c < end; c++) {
            long d = distance(c, bestDist, t0, t1, t2, t3, t4, t5);
            if (bestDist > d) {
                if (first[c] < 0) {
                    best = c;
                    bestDist = d;
                } else {
                    int found = searchSub(c, best, bestDist, t0, t1, t2, t3, t4, t5);
                    if (found != best) {
                        // A subtree only returns a different leaf when it is strictly closer.
                        best = found;
                        bestDist = distance(found, Long.MAX_VALUE, t0, t1, t2, t3, t4, t5);
                    }
                }
            }
        }
        return best;
    }

    /** Vanilla {@code Node.distance}; a result {@code >= limit} may be a partial sum. */
    private long distance(int node, long limit, int t0, int t1, int t2, int t3, int t4, int t5) {
        final int[] b = this.bounds;
        int o = node * STRIDE;
        // Integer sums are order-independent; test the usually most selective axes first
        // (continentalness, erosion, then weirdness and depth) so rejections exit early.
        long s = term(t2, b[o + 4], b[o + 5]) + term(t3, b[o + 6], b[o + 7]);
        if (s >= limit) {
            return s;
        }
        s += term(t5, b[o + 10], b[o + 11]) + term(t4, b[o + 8], b[o + 9]);
        if (s >= limit) {
            return s;
        }
        // TargetPoint.toParameterArray() fixes the seventh (offset) coordinate at 0.
        return s + term(t0, b[o], b[o + 1]) + term(t1, b[o + 2], b[o + 3]) + term(0, b[o + 12], b[o + 13]);
    }

    /** {@code Mth.square(Parameter.distance(v))} for bounds and value within +/-2^28. */
    private static long term(int v, int min, int max) {
        long above = (long) v - max;
        long below = (long) min - v;
        long d = above > 0L ? above : Math.max(below, 0L);
        return d * d;
    }

    private int indexOf(Object leafObject) {
        if (leafObject instanceof LeafSlot) {
            LeafSlot slot = (LeafSlot) leafObject;
            int index = slot.superchunk$flatIndex();
            return index >= 0 && index < this.leaf.length && this.leaf[index] == leafObject ? index : -1;
        }
        Integer index = this.leafIndex.get(leafObject);
        return index == null ? -1 : index;
    }

    private static boolean fits(long v) {
        return v >= -LIMIT && v <= LIMIT;
    }

    // ---------------------------------------------------------------- construction

    /**
     * Flattens the {@code Climate.RTree} behind {@code list}, or returns {@code null} when its shape
     * is not exactly vanilla's: unknown node classes, a dimension count other than 7, bounds
     * outside +/-2^28, null values, or leaves shared with another index. Callers keep the vanilla
     * search in that case. Must be called at most once per tree (callers synchronize).
     * 1122-ADAPT: {@code Climate.ParameterList} does not exist in 1.12.2; {@code list} is taken as
     * {@code Object} and its {@code index} field is read reflectively exactly as upstream did. In
     * 1.12.2 this necessarily refuses (no such class/field) — see {@link #buildFromFlat} for the
     * native construction. Keeping the reflective path preserves upstream's refusal reasons shape.
     */
    public static FlatClimateIndex build(Object list) {
        try {
            return buildTree(Access.get().listIndex.get(list));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return refuse(e.toString());
        }
    }

    /**
     * 1122-ADAPT (native construction, no upstream counterpart): builds the same flat index from
     * explicit per-node data — {@code boundsFlat[node * 14 + 2*d]} / {@code [.. + 1]} are the min/max
     * of dimension {@code d} (7 dimensions, upstream order), {@code firstChild[node]} is the first
     * consecutive child index or -1 for a leaf, {@code childCount[node]} the subtree width,
     * {@code leaves}/{@code values} the leaf objects and their payloads (e.g. biome ids in a
     * GenLayer bridge). Refuses (returns null, sets {@link #lastRefusal()}) on exactly upstream's
     * conditions that can be checked here: length mismatches, bounds outside +/-2^28, null leaf
     * values, a leaf reachable twice, or a leaf already indexed by another index. Must be called
     * at most once per tree (callers synchronize), as upstream requires.
     */
    public static FlatClimateIndex buildFromFlat(int[] boundsFlat, int[] firstChild, int[] childCount,
                                                 Object[] leaves, Object[] values,
                                                 ThreadLocal<Object> lastResult) {
        try {
            int n = firstChild.length;
            if (n == 0 || boundsFlat.length != n * STRIDE || childCount.length != n
                    || leaves.length != n || values.length != n || lastResult == null) {
                return refuse("flat arrays do not agree on node count");
            }
            IdentityHashMap<Object, Integer> leafIndex = new IdentityHashMap<Object, Integer>();
            for (int i = 0; i < n; i++) {
                for (int d = 0; d < 7; d++) {
                    int lo = boundsFlat[i * STRIDE + 2 * d];
                    int hi = boundsFlat[i * STRIDE + 2 * d + 1];
                    if (!fits(lo) || !fits(hi)) {
                        return refuse("bounds outside +/-2^28 at node " + i);
                    }
                }
                if (firstChild[i] < 0) {
                    if (values[i] == null || leaves[i] == null) {
                        return refuse("null leaf value");
                    }
                    if (leafIndex.put(leaves[i], Integer.valueOf(i)) != null) {
                        return refuse("leaf reachable twice");
                    }
                } else if (firstChild[i] + childCount[i] > n || childCount[i] <= 0) {
                    return refuse("subtree children out of range at node " + i);
                }
            }
            // Record indices last, and only on leaves no other index has claimed.
            for (int i = 0; i < n; i++) {
                if (leaves[i] instanceof LeafSlot) {
                    LeafSlot slot = (LeafSlot) leaves[i];
                    if (slot.superchunk$flatIndex() >= 0) {
                        return refuse("leaf already indexed by another list");
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                if (leaves[i] instanceof LeafSlot) {
                    ((LeafSlot) leaves[i]).superchunk$setFlatIndex(i);
                }
            }
            return new FlatClimateIndex(boundsFlat, firstChild, childCount, leaves, values, lastResult, leafIndex);
        } catch (RuntimeException | LinkageError e) {
            return refuse(e.toString());
        }
    }

    /** Why the last {@link #build} on this thread returned {@code null}. */
    private static final ThreadLocal<String> REFUSAL = new ThreadLocal<String>();

    public static String lastRefusal() {
        return REFUSAL.get();
    }

    private static FlatClimateIndex refuse(String reason) {
        REFUSAL.set(reason);
        return null;
    }

    @SuppressWarnings("unchecked")
    private static FlatClimateIndex buildTree(Object rtree) {
        try {
            Access a = Access.get();
            if (rtree == null || rtree.getClass() != a.rtree) {
                return refuse("not a vanilla RTree: " + rtree);
            }
            Object root = a.root.get(rtree);
            ThreadLocal<Object> lastResult = (ThreadLocal<Object>) a.lastResult.get(rtree);
            if (root == null || lastResult == null) {
                return refuse("missing root or warm-start state");
            }
            // Breadth-first numbering: a subtree's children receive consecutive indices.
            List<Object> nodes = new ArrayList<Object>();
            ArrayDeque<Integer> queue = new ArrayDeque<Integer>();
            nodes.add(root);
            queue.add(Integer.valueOf(0));
            List<int[]> ranges = new ArrayList<int[]>();
            ranges.add(null);
            while (!queue.isEmpty()) {
                int index = queue.poll().intValue();
                Object node = nodes.get(index);
                if (node.getClass() == a.subtree) {
                    Object[] children = (Object[]) a.children.get(node);
                    if (children == null || children.length == 0) {
                        return refuse("empty subtree");
                    }
                    ranges.set(index, new int[] {nodes.size(), children.length});
                    for (int ci = 0; ci < children.length; ci++) {
                        Object child = children[ci];
                        if (child == null) {
                            return refuse("null child");
                        }
                        queue.add(Integer.valueOf(nodes.size()));
                        nodes.add(child);
                        ranges.add(null);
                    }
                } else if (node.getClass() != a.leaf) {
                    return refuse("unknown node class " + node.getClass().getName());
                }
            }
            int n = nodes.size();
            int[] bounds = new int[n * STRIDE];
            int[] first = new int[n];
            int[] count = new int[n];
            Object[] leaves = new Object[n];
            Object[] values = new Object[n];
            IdentityHashMap<Object, Integer> leafIndex = new IdentityHashMap<Object, Integer>();
            Access access = Access.get();
            for (int i = 0; i < n; i++) {
                Object node = nodes.get(i);
                // 1122-ADAPT: upstream cast to Climate.Parameter[] and called p.min()/p.max()
                // record accessors. The reflective fields are read by name here (min/max may be
                // fields or accessor methods in the 1.21 classes); in 1.12.2 Access.get() has
                // already refused, so this path is unreachable in this port.
                Object[] space = (Object[]) access.parameterSpace.get(node);
                if (space == null || space.length != 7) {
                    return refuse("parameter space is not 7-dimensional");
                }
                for (int d = 0; d < 7; d++) {
                    Object p = space[d];
                    if (p == null) {
                        return refuse("bounds outside +/-2^28: " + p);
                    }
                    long lo = parameterBound(p, "min");
                    long hi = parameterBound(p, "max");
                    if (!fits(lo) || !fits(hi)) {
                        return refuse("bounds outside +/-2^28: " + p);
                    }
                    bounds[i * STRIDE + 2 * d] = (int) lo;
                    bounds[i * STRIDE + 2 * d + 1] = (int) hi;
                }
                int[] range = ranges.get(i);
                if (range == null) {
                    Object v = access.value.get(node);
                    if (v == null || leafIndex.put(node, Integer.valueOf(i)) != null) {
                        return refuse(v == null ? "null leaf value" : "leaf reachable twice");
                    }
                    first[i] = -1;
                    leaves[i] = node;
                    values[i] = v;
                } else {
                    first[i] = range[0];
                    count[i] = range[1];
                }
            }
            // Record indices last, and only on leaves no other index has claimed.
            for (int i = 0; i < n; i++) {
                if (leaves[i] instanceof LeafSlot && ((LeafSlot) leaves[i]).superchunk$flatIndex() >= 0) {
                    return refuse("leaf already indexed by another list");
                }
            }
            for (int i = 0; i < n; i++) {
                if (leaves[i] instanceof LeafSlot) {
                    ((LeafSlot) leaves[i]).superchunk$setFlatIndex(i);
                }
            }
            return new FlatClimateIndex(bounds, first, count, leaves, values, lastResult, leafIndex);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return refuse(e.toString());
        }
    }

    // 1122-ADAPT: reflective min()/max() reader for the (unreachable in 1.12.2) 1.21 Parameter
    // shape; upstream called the record accessors directly. Throws via refusal-equivalent:
    // an unreadable bound is reported by buildTree's catch.
    private static long parameterBound(Object parameter, String accessor) throws ReflectiveOperationException {
        try {
            return ((Number) parameter.getClass().getMethod(accessor).invoke(parameter)).longValue();
        } catch (NoSuchMethodException e) {
            Field f = parameter.getClass().getDeclaredField(accessor);
            f.setAccessible(true);
            return ((Number) f.get(parameter)).longValue();
        }
    }

    /** Reflective access to the package-private tree classes, resolved once; used only while building. */
    private static final class Access {
        private static volatile Access instance;

        final Class<?> rtree;
        final Class<?> subtree;
        final Class<?> leaf;
        final Field root;
        final Field lastResult;
        final Field children;
        final Field parameterSpace;
        final Field value;
        final Field listIndex;

        private Access() throws ReflectiveOperationException {
            // 1122-ADAPT: upstream loaded via Climate.class.getClassLoader(); Climate does not
            // exist in 1.12.2, so this port loads via FlatClimateIndex's own loader under the
            // same fully-qualified 1.21 names. Resolution necessarily fails in 1.12.2 and
            // build() refuses with that reason -- the intended transcription behaviour.
            ClassLoader loader = FlatClimateIndex.class.getClassLoader();
            this.rtree = Class.forName(RTREE, false, loader);
            Class<?> node = Class.forName(NODE, false, loader);
            this.subtree = Class.forName(SUBTREE, false, loader);
            this.leaf = Class.forName(LEAF, false, loader);
            this.root = handle(this.rtree, "root");
            this.lastResult = handle(this.rtree, "lastResult");
            this.children = handle(this.subtree, "children");
            this.parameterSpace = handle(node, "parameterSpace");
            this.value = handle(this.leaf, "value");
            // 1122-ADAPT: upstream handle(Climate.ParameterList.class, "index"); the 1.21 class
            // name is resolved reflectively here for the same reason as above.
            this.listIndex = handle(Class.forName(
                    "net.minecraft.world.level.biome.Climate$ParameterList", false, loader), "index");
        }

        private static Field handle(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        static Access get() throws ReflectiveOperationException {
            Access a = instance;
            if (a == null) {
                a = new Access();
                instance = a;
            }
            return a;
        }
    }
}
