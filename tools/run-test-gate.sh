#!/usr/bin/env bash
# run-test-gate.sh — superchunk-1122 test ゲート恒常化スクリプト (q-superchunk-port-0059)
#
# ★ VM 専用ゲート ★ 前提は Vulkan device 不在 (現行 VM)。VK 系 9 件
# はデバイス不在で skip され skipped=9 になる。
# 固定点は 2026-12-17 に q-superchunk-port-0328 で再 pin: main 0190e8b +
# POPULATED 依存是正 (ChunkStageDependenciesTest 追加) の VM 実走
# 171 tests / 50 suites が現行値。q-superchunk-port-0331 で
# GenuineDemandPromotionTest (+4 tests / +1 suite) を追加し
# 175 tests / 51 suites へ再 pin (VM 実走で裏取り)。旧 pin (161/47) は IcePassParityTest /
# StructureSpatialIndexTest を含んでおらず 0190e8b 時点で既に陳腐化して
# いた (実走 168/49)。ブランチ fix/cand3resid-1216 上の 170/50 は
# 未着地コミット (q-0324/0327) を含む別構成の値で、本 pin とは別物。
# PC 等で Vulkan device が見えれば VK 系が実行されて skipped が減り固定点
# 不一致で FAIL するが、それは製品欠陥ではなく固定点の環境依存である。
# PC の合否判定にこのスクリプトを使うな (PC 判定には別固定点が要る)
# (q-superchunk-port-0101)。
#
# gate46 完走形を 1 コマンドへ固定したもの:
#   JDK 25 + GRADLE_USER_HOME=guh46 + IPv4 優先 (GRADLE_OPTS / JAVA_TOOL_OPTIONS 両方)
#   + プロキシ env unset + ./gradlew test --offline --no-build-cache -x downloadFernflower
#   （cleanTest を前置して test タスクの up-to-date 判定による未実行を防ぐ）
#
# 実行後に build/test-results/test/TEST-*.xml を集計し、固定点
#   176 tests / 0 failures / 0 errors / 12 skipped / 51 suites
# と一致しなければ exit 1 で落ちる。suite 数だけでは非空のままの
# suite 間テスト移動・suite 改名を検出できないため、suite 名集合と
# suite 別 tests 件数も expected_suites として固定する (q-superchunk-port-0099)。
# skipped 総数だけでは suite 間の skipped 入れ替えを検出できないため、
# suite 別 skipped 分布も (tests, skipped) 対で固定する (q-superchunk-port-0100)。
# さらに同一 suite 内の実行<->skipped 入れ替え・テスト改名は件数不変で
# 上記では未検出のため、suite 別 (testcase名, skipped有無) 集合も固定する
# (q-superchunk-port-0101)。
set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_DIR"

export JAVA_HOME="${JAVA_HOME_OVERRIDE:-$HOME/.gradle/jdks/eclipse_adoptium-25-amd64-linux.2}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME_OVERRIDE:-$HOME/workspace/superchunk-port/guh46}"
IPV4_OPT="-Djava.net.preferIPv4Stack=true"
export GRADLE_OPTS="${GRADLE_OPTS:-} $IPV4_OPT"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} $IPV4_OPT"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY all_proxy ALL_PROXY || true

echo "[gate] HEAD: $(git rev-parse --short HEAD)"
echo "[gate] JAVA_HOME=$JAVA_HOME"
echo "[gate] GRADLE_USER_HOME=$GRADLE_USER_HOME"

./gradlew cleanTest test --offline --no-build-cache -x downloadFernflower

python3 - <<'PYEOF'
import glob, sys, xml.etree.ElementTree as ET

files = sorted(glob.glob("build/test-results/test/TEST-*.xml"))
if not files:
    print("[gate] FAIL: no TEST-*.xml found", file=sys.stderr)
    sys.exit(1)

tot = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
actual_suites = {}
actual_cases = {}
for f in files:
    r = ET.parse(f).getroot()
    for k in tot:
        tot[k] += int(r.get(k, 0))
    name = r.get("name")
    if not name:
        print(f"[gate] FAIL: missing suite name in {f}", file=sys.stderr)
        sys.exit(1)
    if name in actual_suites:
        print(f"[gate] FAIL: duplicate suite name {name}", file=sys.stderr)
        sys.exit(1)
    actual_suites[name] = (int(r.get("tests", 0)), int(r.get("skipped", 0)))
    case_list = []
    for tc in r.findall("testcase"):
        tc_name = tc.get("name")
        if not tc_name:
            print(f"[gate] FAIL: missing testcase name in suite {name} ({f})", file=sys.stderr)
            sys.exit(1)
        if tc.get("classname") != name:
            print(f"[gate] FAIL: suite {name}: testcase {tc_name} classname={tc.get('classname')}", file=sys.stderr)
            sys.exit(1)
        case_list.append((tc_name, tc.find("skipped") is not None))
    if len(case_list) != int(r.get("tests", 0)):
        print(f"[gate] FAIL: suite {name}: testcase elements={len(case_list)} != tests attr={r.get('tests')}", file=sys.stderr)
        sys.exit(1)
    if len(set(case_list)) != len(case_list):
        print(f"[gate] FAIL: suite {name}: duplicate testcase entries {sorted(case_list)}", file=sys.stderr)
        sys.exit(1)
    actual_cases[name] = set(case_list)
    for attr, child in (("skipped", "skipped"), ("failures", "failure"), ("errors", "error")):
        child_count = sum(1 for tc in r.findall("testcase") if tc.find(child) is not None)
        if child_count != int(r.get(attr, 0)):
            print(f"[gate] FAIL: suite {name}: {child} elements={child_count} != {attr} attr={r.get(attr)}", file=sys.stderr)
            sys.exit(1)
    print(f"  {r.get('name')}: tests={r.get('tests')} failures={r.get('failures')} errors={r.get('errors')} skipped={r.get('skipped')}")

expected = {"tests": 180, "failures": 0, "errors": 0, "skipped": 12}
expected_suites = {
    "dev.superchunk.Bundle340ContractTest": (4, 0),
    "dev.superchunk.NoUnregisteredMixinsTest": (1, 0),
    "dev.superchunk.PopulateGateContractTest": (4, 0),
    "dev.superchunk.PulsarLayerContractTest": (6, 0),
    "dev.superchunk.SuperChunkDiagLeadTest": (1, 0),
    "dev.superchunk.SuperChunkMixinPluginStandDownTest": (3, 0),
    "dev.superchunk.WorldServerTickSyncMixinTest": (2, 0),
    "dev.superchunk.chunkio.AsyncAnvilIoTest": (4, 0),
    "dev.superchunk.chunkio.AsyncSerializationManagerTest": (1, 0),
    "dev.superchunk.chunkio.DirectChunkNbtEncoderTest": (3, 0),
    "dev.superchunk.chunkio.ExistingRegionFilesTest": (1, 0),
    "dev.superchunk.chunkio.PaletteCountingTest": (4, 0),
    "dev.superchunk.chunkio.PlainBufferedOutputStreamTest": (1, 0),
    "dev.superchunk.com.ishland.c2me.base.common.scheduler.SchedulingManagerTest": (1, 0),
    "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkStageDependenciesTest": (3, 0),
    "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.GenuineDemandPromotionTest": (4, 0),
    "dev.superchunk.com.ishland.flowsched.executor.ExecutorManagerTest": (2, 0),
    "dev.superchunk.com.ishland.flowsched.scheduler.SchedStatsWiringTest": (1, 1),
    "dev.superchunk.com.ishland.flowsched.scheduler.StatusAdvancingSchedulerTest": (10, 0),
    "dev.superchunk.com.ishland.flowsched.structs.DynamicPriorityQueueTest": (5, 0),
    "dev.superchunk.config.SuperChunkConfigTest": (21, 0),
    "dev.superchunk.gpu.K1BypassTest": (3, 0),
    "dev.superchunk.gpu.NetherEndCpuReferenceTest": (3, 0),
    "dev.superchunk.gpu.NetherEndVkTerrainLiveTest": (2, 2),
    "dev.superchunk.gpu.OptBenchTest": (1, 1),
    "dev.superchunk.gpu.OptCpuBenchTest": (1, 1),
    "dev.superchunk.gpu.OptCpuGateTest": (1, 0),
    "dev.superchunk.gpu.OptGateTest": (1, 1),
    "dev.superchunk.gpu.VkBatchSteadyBenchTest": (1, 1),
    "dev.superchunk.gpu.VkMinableRunsParityTest": (1, 1),
    "dev.superchunk.gpu.VkNetherEndParityTest": (2, 2),
    "dev.superchunk.gpu.VkOverworldParityTest": (2, 2),
    "dev.superchunk.lithium.BiomeTemperatureNoiseCacheTest": (1, 0),
    "dev.superchunk.lithium.BlockPatternMatchingWiringTest": (2, 0),
    "dev.superchunk.lithium.FluidFlowSearchTest": (7, 0),
    "dev.superchunk.lithium.GameRulesMixinWiringTest": (1, 0),
    "dev.superchunk.lithium.LowRiskBundleTest": (4, 0),
    "dev.superchunk.lithium.PathNodeTypeCacheTest": (3, 0),
    "dev.superchunk.lithium.StateFlagCacheTest": (3, 0),
    "dev.superchunk.lithium.hopper.LithiumStackListMinecartCrashTest": (4, 0),
    "dev.superchunk.scheduler.PopulatePoolTest": (5, 0),
    "dev.superchunk.scheduler.TerrainPrefetchPoolTest": (18, 0),
    "dev.superchunk.worldgen.DecorationBiomesFrameTest": (4, 0),
    "dev.superchunk.worldgen.EndIslandCacheTest": (2, 0),
    "dev.superchunk.worldgen.FastNoiseCacheTest": (2, 0),
    "dev.superchunk.worldgen.FastNoiseOctavesTest": (4, 0),
    "dev.superchunk.worldgen.FastRandomTest": (1, 0),
    "dev.superchunk.worldgen.IcePassParityTest": (2, 0),
    "dev.superchunk.worldgen.MinableRunsTest": (4, 0),
    "dev.superchunk.worldgen.StructureSpatialIndexTest": (5, 0),
    "dev.superchunk.worldgen.SurfaceFastParityTest": (4, 0),
    "dev.superchunk.worldgen.ThreadLocalIntCacheTest": (4, 0),
}
expected_cases = {
    "dev.superchunk.NoUnregisteredMixinsTest": {
        ("allMixinClassesAreRegisteredAndAllRegisteredMixinsExist()", False),
    },
    "dev.superchunk.PopulateGateContractTest": {
        ("decorationFrameMixinIsRegisteredAndTargetsChunkPopulate()", False),
        ("oldLeakingBracketIsGone()", False),
        ("populatePoolCloseIsWiredIntoLifecycle()", False),
        ("providerMixinSynchronizesLoadedChunks()", False),
    },
    "dev.superchunk.PulsarLayerContractTest": {
        ("blockLightHookMixinTargetsBlock()", False),
        ("mixinConfigRegistersBlockLightHookAndChunkFastBuilder()", False),
        ("neitherPulsarNorRivalKeepsChunkFastBuilder()", False),
        ("pulsarAloneKeepsChunkFastBuilder()", False),
        ("rivalAloneStandsDownChunkFastBuilder()", False),
        ("rivalWinsWhenBothPresent()", False),
    },
    "dev.superchunk.SuperChunkDiagLeadTest": {
        ("leadBucketsMatchRegisteredBoundaries()", False),
    },
    "dev.superchunk.SuperChunkMixinPluginStandDownTest": {
        ("loliAsmDoesNotStandDownNonOverlappingLithiumClusters()", False),
        ("pulsarAndRivalLightingStandDownOnlyOverlappingLightingMixins()", False),
        ("universalTweaksStandsDownOnlyOverlappingFeatures()", False),
    },
    "dev.superchunk.WorldServerTickSyncMixinTest": {
        ("concurrentOffThreadEnqueueDrainsAllOpsWithoutLoss()", False),
        ("tickSyncMixinIsRegisteredAndCoversAllTickListEntryPoints()", False),
    },
    "dev.superchunk.chunkio.AsyncAnvilIoTest": {
        ("differentStripesRunInParallel()", False),
        ("failedStripedTaskDoesNotJamStripe()", False),
        ("stripedTasksRunInOrderPerStripe()", False),
        ("submitReturnsValuesAndCountsCompletions()", False),
    },
    "dev.superchunk.chunkio.AsyncSerializationManagerTest": {
        ("stripeIsStablePerRegionFileAndDiffersAcrossRegions()", False),
    },
    "dev.superchunk.chunkio.DirectChunkNbtEncoderTest": {
        ("chunkLevelShapedTreeIsBitExactAndRoundTrips()", False),
        ("emptyCompoundIsBitExact()", False),
        ("everyTagTypeIsBitExact()", False),
    },
    "dev.superchunk.chunkio.ExistingRegionFilesTest": {
        ("readFromNeverWrittenRegionReturnsNullAndCreatesNothing()", False),
    },
    "dev.superchunk.chunkio.PaletteCountingTest": {
        ("allZeroStorageIsOneEntry()", False),
        ("countsMatchNaiveWalkForEveryBitWidth()", False),
        ("entriesSpanningLongBoundaries()", False),
        ("partialLastLong()", False),
    },
    "dev.superchunk.chunkio.PlainBufferedOutputStreamTest": {
        ("matchesJdkBufferedOutputStreamChunkingAndBytes()", False),
    },
    "dev.superchunk.com.ishland.c2me.base.common.scheduler.SchedulingManagerTest": {
        ("ringPriorityIsDistanceScaledAndCappedBelowPopulate()", False),
    },
    "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkStageDependenciesTest": {
        ("baseAndAccessibleHaveNoDependencies()", False),
        ("populatedGateIsEastSouthSouthEastAtAccessible()", False),
        ("populatedGateNeverIncludesSelfOrWestNorthNeighbours()", False),
    },
    "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.GenuineDemandPromotionTest": {
        ("chunkAtPlayerPositionIsDemanded()", False),
        ("chunkExactlyAtViewDistanceIsDemanded()", False),
        ("chunkBeyondViewDistanceOnEitherAxisIsNotDemanded()", False),
        ("chebyshevNotEuclideanDiagonalCountsOnce()", False),
    },
    "dev.superchunk.com.ishland.flowsched.executor.ExecutorManagerTest": {
        ("higherPriorityRunsFirstOnSingleWorker()", False),
        ("submitReturnsFutureWithValue()", False),
    },
    "dev.superchunk.com.ishland.flowsched.scheduler.SchedStatsWiringTest": {
        ("schedulerEventsFeedCounters()", True),
    },
    "dev.superchunk.com.ishland.flowsched.scheduler.StatusAdvancingSchedulerTest": {
        ("abortDowngradesAndClearsItem()", False),
        ("adoptRaisesStatusAndEvictSettledBoundsCache()", False),
        ("advancesThroughWorkerAndMainStages()", False),
        ("alreadySatisfiedTicketCompletesImmediately()", False),
        ("dependencyGatesAdvancementUntilNeighbourReachesStatus()", False),
        ("downgradeToInitialDropsSettledHolder()", False),
        ("failureFailsTicketAndNewTicketRetries()", False),
        ("higherPriorityTicketIsDispatchedFirst()", False),
        ("prewarmOrderAndGates()", False),
        ("workerPoolAdvancesWithoutHelping()", False),
    },
    "dev.superchunk.com.ishland.flowsched.structs.DynamicPriorityQueueTest": {
        ("heapInvariantUnderMixedOperations()", False),
        ("pollMatchingSkipsNonMatching()", False),
        ("pollsInPriorityOrderWithFifoTies()", False),
        ("removeAndDuplicateOffer()", False),
        ("updatePriorityReordersQueuedItems()", False),
    },
    "dev.superchunk.config.SuperChunkConfigTest": {
        ("bomAndEscapedWhitespaceValuesAreRespected(Path)", False),
        ("compositeBomCrlfContinuationEscapedKeysMigrateAndCrStampMatches(Path)", False),
        ("continuationLogicalLinesMigrateAndStampEffectively(Path)", False),
        ("escapedKeysMigrateAndStampEffectively(Path)", False),
        ("fromPropertiesDoesNotMigrate()", False),
        ("futureAndInvalidConfigVersionHandling(Path)", False),
        ("legacyNonOldDefaultValuesOnlyGetStamped(Path)", False),
        ("malformedUnicodeEscapeFallsBackToDefaults(Path)", False),
        ("migratesLegacyRadiusAndDwellTogether(Path)", False),
        ("migratesLegacyRadiusOnePreservingOtherLines(Path)", False),
        ("migrationHandlesSyntaxVariantsDuplicatesAndComments(Path)", False),
        ("migrationPreservesCrlfAndMissingTrailingNewline(Path)", False),
        ("parsesOverridesAndClampsBounds()", False),
        ("threadsAutoParsesToDynamicDefault()", False),
        ("version1DwellMigratesButRadiusUntouched(Path)", False),
        ("version1NonOldDwellValuesOnlyGetStamped(Path)", False),
        ("version2ThreadsEqualToDefaultMigratesToAuto(Path)", False),
        ("version2ThreadsNotDefaultOnlyGetsStampedAndNonDefaultCfgWritesPin(Path)", False),
        ("version3ExplicitDwell250IsUntouched(Path)", False),
        ("versionedExplicitRadiusOneIsUntouched(Path)", False),
        ("writesDefaultFileAndReloadsIdentically(Path)", False),
    },
    "dev.superchunk.gpu.K1BypassTest": {
        ("bypassBelowEfficientBatchSize()", False),
        ("diagOffByDefault()", False),
        ("genLockFlagIsThreadLocalAndClearable()", False),
    },
    "dev.superchunk.gpu.NetherEndCpuReferenceTest": {
        ("applyPrimerPreservesUpperHalf()", False),
        ("endCpuReferenceMatchesVanilla()", False),
        ("netherCpuReferenceMatchesVanilla()", False),
    },
    "dev.superchunk.gpu.NetherEndVkTerrainLiveTest": {
        ("endBridgeMatchesVanillaPrimerAndBuffer()", True),
        ("hellBridgeMatchesVanillaPrimerAndBuffer()", True),
    },
    "dev.superchunk.gpu.OptBenchTest": {
        ("benchPrimaryCase()", True),
    },
    "dev.superchunk.gpu.OptCpuBenchTest": {
        ("benchPrimaryCaseCpu()", True),
    },
    "dev.superchunk.gpu.OptCpuGateTest": {
        ("cpuOutputsMatchFrozenHashes()", False),
    },
    "dev.superchunk.gpu.OptGateTest": {
        ("allCasesBitExact()", True),
    },
    "dev.superchunk.gpu.VkBatchSteadyBenchTest": {
        ("steadyStatePerChunk()", True),
    },
    "dev.superchunk.gpu.VkMinableRunsParityTest": {
        ("vkRunsMatchCpuBitExact()", True),
    },
    "dev.superchunk.gpu.VkNetherEndParityTest": {
        ("vkEndParity()", True),
        ("vkNetherParity()", True),
    },
    "dev.superchunk.gpu.VkOverworldParityTest": {
        ("vkOverworldParityAmplified64Chunks()", True),
        ("vkOverworldParityDefault256Chunks()", True),
    },
    "dev.superchunk.lithium.BiomeTemperatureNoiseCacheTest": {
        ("cachedNoiseIsBitExactAcrossCoordinatesAndEdgeCases()", False),
    },
    "dev.superchunk.lithium.BlockPatternMatchingWiringTest": {
        ("blockPatternMixinRegisteredAndStandsDownWithLoliASM()", False),
        ("blockSearchCountsAndShortCircuitsAtFindMax()", False),
    },
    "dev.superchunk.lithium.FluidFlowSearchTest": {
        ("adjacentHoleWinsAlone()", False),
        ("corridorLayoutsMatchVanilla()", False),
        ("fullyBlockedFlowsNowhere()", False),
        ("openFieldWithNoHolesFlowsEverywhere()", False),
        ("randomLayoutsMatchVanilla()", False),
        ("sourceCellItselfCanBeTheHole()", False),
        ("sourceHoleLosesToCloserHole()", False),
    },
    "dev.superchunk.lithium.GameRulesMixinWiringTest": {
        ("gameRulesMixinIsRegisteredWithReadAndInvalidationHooks()", False),
    },
    "dev.superchunk.lithium.LowRiskBundleTest": {
        ("fastMathFloorMatchesMathHelper()", False),
        ("fastMathSinCosAreBitIdenticalToMathHelper()", False),
        ("long2FloatMapRoundTripsOverwritesAndClears()", False),
        ("objectPoolReusesReleasedInstancesAndCapsSize()", False),
    },
    "dev.superchunk.lithium.PathNodeTypeCacheTest": {
        ("hookOverridingBlocksAreExcluded()", False),
        ("storeLookupRoundTrips()", False),
        ("vanillaBlocksAreCacheable()", False),
    },
    "dev.superchunk.lithium.StateFlagCacheTest": {
        ("cachedValuesMatchStateValues()", False),
        ("overridingBlockIsExcludedAndServedByHook()", False),
        ("vanillaBlocksAreCacheable()", False),
    },
    "dev.superchunk.lithium.hopper.LithiumStackListMinecartCrashTest": {
        ("chestMinecartNonEmptyUpgradeDoesNotThrowClassCastException()", False),
        ("inPlaceCountMutationReflectsInSignalStrengthWithoutChangePublisher()", False),
        ("itemStackMixinRegisteredAndStandsDownWithLoliASM()", False),
        ("listMutationsSetChangedALotAndClearDoNotThrow()", False),
    },
    "dev.superchunk.scheduler.PopulatePoolTest": {
        ("heldEntryReschedulesAfterRelease()", False),
        ("heldEntryRunsOnceAcrossResubmitsWhileUnreleased()", False),
        ("joinKeepsActiveHoldAndDropsReleasedHold()", False),
        ("plainSubmitDoesNotRescheduleActiveHold()", False),
        ("plainSubmitStillReschedulesAfterCompletion()", False),
    },
    "dev.superchunk.scheduler.TerrainPrefetchPoolTest": {
        ("batchFailureCountsPerPositionAndDoesNotPoisonPool()", False),
        ("batchPartialResultLeavesMissingPositionsReschedulable()", False),
        ("batchPrefetchSubmitsWholeRingAsOneTask()", False),
        ("cacheEvictsEldestBeyondCapacity()", False),
        ("capDropNegativeCacheSuppressesReRegistrationUntilTtlExpiry()", False),
        ("coalescingAccumulatesLoneArrivalsUntilThreshold()", False),
        ("coalescingAdmissionCapBoundsInFlightPlusPending()", False),
        ("coalescingDwellExpiryFlushesBelowThreshold()", False),
        ("coalescingUrgentFlushPullsRequestedPositionSynchronously()", False),
        ("generatorFailureIsCountedAndDoesNotPoisonPool()", False),
        ("invalidateDuringBatchDropsOnlyThatPosition()", False),
        ("keyMatchesChunkPosAsLongLayout()", False),
        ("knownPredicateSkipsGeneration()", False),
        ("offsetDwellScalesByDiscoveryOffset()", False),
        ("prefetchGeneratesOnceAndPollConsumes()", False),
        ("ringOffsetsAreNearestFirstAndComplete()", False),
        ("ringScanMemoSkipsSameCentreWithinInterval()", False),
        ("singleFreshPositionFallsBackToPerPositionPath()", False),
    },
    "dev.superchunk.worldgen.DecorationBiomesFrameTest": {
        ("beginEndLeavesNoFrame()", False),
        ("endWithoutFrameIsNoOp()", False),
        ("nestedFramesRestoreInOrder()", False),
        ("throwingPopulateStillClosesFrame()", False),
    },
    "dev.superchunk.worldgen.EndIslandCacheTest": {
        ("cacheIsBounded()", False),
        ("missReturnsNullAndPutRoundTrips()", False),
    },
    "dev.superchunk.worldgen.FastNoiseCacheTest": {
        ("cachesCapturePerInstanceAndStaysBitExact()", False),
        ("nullSourceIsIneligible()", False),
    },
    "dev.superchunk.worldgen.FastNoiseOctavesTest": {
        ("airSkippingSetBlocksMatchesReferenceBitForBit()", False),
        ("matchesCpuReferenceOracleBitForBit()", False),
        ("matchesRealVanillaNoiseGeneratorOctavesBitForBit()", False),
        ("reusedOutputArrayIsZeroedLikeVanilla()", False),
    },
    "dev.superchunk.worldgen.FastRandomTest": {
        ("bitExactParityWithJavaUtilRandom()", False),
    },
    "dev.superchunk.Bundle340ContractTest": {
        ("aggregatorDedupesAndFlushes()", False),
        ("aggregatorStandsDownWithRival()", False),
        ("aggregatorWiredOnlyInChunkSystemNotPopulatePool()", False),
        ("icePassUsesSrgAliasesAndPerClassCaches()", False),
    },
    "dev.superchunk.worldgen.IcePassParityTest": {
        ("icePassMatchesVanillaLoop()", False),
        ("icePassStandsDownWhenChunkMissing()", False),
    },
    "dev.superchunk.worldgen.MinableRunsTest": {
        ("matchesVanillaAcrossVanillaVeinSizes()", False),
        ("matchesVanillaNearBuildHeightAndWithLightEmittingOre()", False),
        ("matchesVanillaWithCustomPredicate()", False),
        ("runMatchesBruteForceSphereTest()", False),
    },
    "dev.superchunk.worldgen.StructureSpatialIndexTest": {
        ("boxSpanningCellsIsFoundFromEachSide()", False),
        ("chunkQueryOnlyVisitsItsCell()", False),
        ("duplicatesAndNoBox()", False),
        ("negativeCoordinatesUseFloorCells()", False),
        ("removeAndReindex()", False),
    },
    "dev.superchunk.worldgen.SurfaceFastParityTest": {
        ("fastRandomNextInt5AndSkipMatchJavaRandomBitExactly()", False),
        ("surfaceGradientDirectMatchesVanillaBiomeGenerateBiomeTerrainBitExactly()", False),
        ("surfaceMixinsRegisteredWithDualSrgSpellingsAndNoWrapMethod()", False),
        ("surfaceSystemFastMatchesVanillaReplaceBiomeBlocksBitExactly()", False),
    },
    "dev.superchunk.worldgen.ThreadLocalIntCacheTest": {
        ("cacheSizesReportVanillaFormat()", False),
        ("largeArraysGrowToRequestedSize()", False),
        ("poolsAreIsolatedPerThread()", False),
        ("smallArraysAre256AndReusedAfterReset()", False),
    },
}
print(f"[gate] total: {tot} (suites={len(files)})")
if tot != expected or actual_suites != expected_suites or actual_cases != expected_cases:
    print(f"[gate] FAIL: expected {expected} suites={len(expected_suites)}", file=sys.stderr)
    print("[gate] note: 本ゲートは fp64 OpenCL device 不在環境 (VM) 前提。PC 等での不一致は想定内であり製品欠陥ではない", file=sys.stderr)
    for name in sorted(set(expected_suites) | set(actual_suites)):
        if actual_suites.get(name) != expected_suites.get(name):
            print(f"[gate]   suite {name}: expected (tests,skipped)={expected_suites.get(name)} actual (tests,skipped)={actual_suites.get(name)}", file=sys.stderr)
    for name in sorted(set(expected_cases) | set(actual_cases)):
        exp_c = expected_cases.get(name, set())
        act_c = actual_cases.get(name, set())
        if exp_c != act_c:
            print(f"[gate]   suite {name}: missing cases={sorted(exp_c - act_c)} extra cases={sorted(act_c - exp_c)}", file=sys.stderr)
    sys.exit(1)
print("[gate] PASS: 180 tests / 0 failures / 0 errors / 12 skipped / 52 suites reproduced")
PYEOF
