package dev.superchunk.lithium.upstream.common.reflection;

import dev.superchunk.lithium.upstream.common.services.PlatformMappingInformation;
import net.minecraft.crash.CrashReport;
import net.minecraft.crash.CrashReportCategory;
import net.minecraft.util.ReportedException;
import net.minecraft.util.math.BlockPos;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.WeakHashMap;

public class ReflectionUtil {

    public static boolean hasMethodOverride(Class<?> clazz, Class<?> superclass, boolean fallbackResult, String methodName, Class<?>... methodArgs) {
        while (clazz != null && clazz != superclass && superclass.isAssignableFrom(clazz)) {
            try {
                clazz.getDeclaredMethod(methodName, methodArgs);
                return true;
            } catch (NoSuchMethodException e) {
                clazz = clazz.getSuperclass();
            } catch (NoClassDefFoundError error) {
                Logger logger = LogManager.getLogger("SuperChunk-Lithium Class Analysis");
                logger.warn("Lithium Class Analysis Error: Class " + clazz.getName() + " cannot be analysed, because" +
                        " getting declared methods crashes with NoClassDefFoundError: " + error.getMessage() +
                        ". This is usually caused by modded" +
                        " entities declaring methods that have a return type or parameter type that is annotated" +
                        " with @Environment(value=EnvType.CLIENT). Loading the type is not possible, because" +
                        " it only exists in the CLIENT environment. The recommended fix is to annotate the method with" +
                        " this argument or return type with the same annotation." +
                        " Lithium handles this error by assuming the class cannot be included in some optimizations.");
                return fallbackResult;
            } catch (Throwable e) {
                final String crashedClass = clazz.getName();
                CrashReport crashReport = new CrashReport("Lithium Class Analysis", e);
                CrashReportCategory crashReportSection = crashReport.makeCategory(e.getClass().toString() + " when getting declared methods.");
                crashReportSection.addCrashSection("Analyzed class", crashedClass);
                crashReportSection.addCrashSection("Analyzed method name", methodName);
                crashReportSection.addCrashSection("Analyzed method args", methodArgs);

                throw new ReportedException(crashReport);
            }
        }
        return false;
    }

    //How to find the remapped methods:
    //1) Run in the debugger: System.out.println(FabricLoader.getInstance().getMappingResolver().getNamespaceData("intermediary").methodNames)
    //2) Ctrl+F for the method name, in this case "onEntityCollision". Make sure to find the correct one.
    // 1.12.2 adaptation (q-0263, resolved in the peripheral wiring pass): 1.21
    // BlockState#entityInside(BlockState, Level, BlockPos, Entity) corresponds to
    // Block#onEntityCollision(World, BlockPos, IBlockState, Entity) in the 1.12.2
    // (MCP/Cleanroom) namespace, SRG name func_180634_a (mcp_stable 39 methods.csv,
    // verified against the RFG srg-mcp.srg for net/minecraft/block/Block). The runtime
    // name is resolved through the registered PlatformMappingInformation service
    // (dev.superchunk.lithium.forge1122.ForgeMappingInformation): MCP in a
    // deobfuscated environment, SRG in production.
    private static final String REMAPPED_ON_ENTITY_COLLISION = PlatformMappingInformation.INSTANCE.mapMethodName(
            "srg", "net/minecraft/block/Block", "func_180634_a",
            "(Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;Lnet/minecraft/entity/Entity;)V",
            "onEntityCollision");
    private static final WeakHashMap<Class<?>, Boolean> CACHED_IS_ENTITY_TOUCHABLE = new WeakHashMap<>();
    public static boolean isBlockStateEntityTouchable(IBlockState operand) {
        Class<? extends Block> blockClazz = operand.getBlock().getClass();
        //Caching results in hashmap as this calculation takes over a second for all blocks together
        Boolean result = CACHED_IS_ENTITY_TOUCHABLE.get(blockClazz);
        if (result != null) {
            return result;
        }
        boolean res = ReflectionUtil.hasMethodOverride(blockClazz, Block.class, true, REMAPPED_ON_ENTITY_COLLISION, World.class, BlockPos.class, IBlockState.class, Entity.class);
        CACHED_IS_ENTITY_TOUCHABLE.put(blockClazz, res);
        return res;
    }
}
