package dev.lull.opt;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Gates every experimental optimisation mixin behind a JVM flag, so one jar can be A/B tested by
 * interleaving runs with and without the flag:
 * <pre>  -Dlab.opt.GoalSelectorMixin=true   or   -Dlab.opt.all=true</pre>
 * Everything is OFF by default: the probe must not change the game unless asked to.
 */
public final class OptMixinPlugin implements IMixinConfigPlugin {
    static {
        dev.lull.optsupport.GameDefaults.ensure();   // a built jar's flags before any is read
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!sleep$decide(targetClassName, mixinClassName)) return false;
        boolean gaveWay = dev.lull.optsupport.MixinYield.yields(targetClassName, mixinClassName)
                || dev.lull.optsupport.MixinYield.needsYielded(mixinClassName) || sleep$givesWayToDfc(mixinClassName)
                || sleep$needsCompanion(mixinClassName);
        if (gaveWay) dev.lull.optsupport.HookFlags.gaveWay(mixinClassName);   // (the parallel runs' guards say why only for these)
        return !gaveWay;
    }

    /**
     * Companion mixins whose consumer/producer dependency is not carried by an added interface:
     * - GenGraph* and WorldgenReactorMixin remove vanilla's worldgen mailbox actor and need ParallelWorldgenMixin's 3x3 FEATURES claims (issue #16);
     * - ChunkIoRegionMixin modifies RegionFile open/header syncing for ChunkIoWorkerMixin and must yield if it gave way (issue #18);
     * - BlockMeshMemoMixin relies on BlockMeshDirtyMixin's setSectionDirty/clearAll/frame hooks for invalidation and eviction.
     */
    private static boolean sleep$needsCompanion(String mixinClassName) {
        String simple = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        if (simple.equals("WorldgenReactorMixin") || simple.startsWith("GenGraph")) {
            if (!dev.lull.optsupport.MixinYield.wouldYield("net.minecraft.server.level.ChunkMap", "dev.lull.opt.ParallelWorldgenMixin")) return false;
            System.out.println("[sleep/opt] " + simple + " not applied: it needs ParallelWorldgenMixin's FEATURES claims, which gave way to another mod");
            return true;
        }
        if (simple.equals("ChunkIoRegionMixin")) {
            if (!dev.lull.optsupport.MixinYield.isUnavailable("net.minecraft.world.level.chunk.storage.IOWorker", "dev.lull.opt.ChunkIoWorkerMixin")) return false;
            System.out.println("[sleep/opt] ChunkIoRegionMixin not applied: it needs ChunkIoWorkerMixin, which gave way to another mod");
            return true;
        }
        if (simple.equals("BlockMeshMemoMixin")) {
            if (!dev.lull.optsupport.MixinYield.wouldYield("net.minecraft.client.renderer.LevelRenderer", "dev.lull.opt.BlockMeshDirtyMixin")) return false;
            System.out.println("[sleep/opt] BlockMeshMemoMixin not applied: it needs BlockMeshDirtyMixin's section-dirty marks, which gave way to another mod");
            return true;
        }
        return false;
    }

    /**
     * Yield density-function rewrites to external density-function compilers:
     * - WorldgenColumnMemoMixin gives way to C2ME (c2me_opts_dfc): our column memos in climate trees are unknown nodes
     *   that force C2ME's compiler back to its interpreted path.
     * - WorldgenNoiseOnceMixin gives way to ByePregen (byepregen) and other NoiseChunk DFC mixins: ByePregen compiles
     *   RandomState.router().finalDensity() into ColumnTemplates keyed by Interpolated marker identity, so swapping the
     *   router in NoiseChunk.<init> leaves 0 matching tokens (Missing runtime NoiseInterpolator).
     */
    private static boolean sleep$givesWayToDfc(String mixinClassName) {
        if (mixinClassName.endsWith(".WorldgenColumnMemoMixin")) {
            var mods = net.neoforged.fml.loading.LoadingModList.get();
            if (mods == null || mods.getModFileById("c2me") == null && mods.getModFileById("c2me_opts_dfc") == null) return false;
            System.out.println("[sleep/opt] WorldgenColumnMemoMixin not applied: C2ME compiles the density functions, and the column memos would keep its compiler out");
            return true;
        }
        if (mixinClassName.endsWith(".WorldgenNoiseOnceMixin")) {
            var mods = net.neoforged.fml.loading.LoadingModList.get();
            if (mods != null && mods.getModFileById("byepregen") != null) {
                System.out.println("[sleep/opt] WorldgenNoiseOnceMixin not applied: ByePregen compiles final density by Interpolated marker identity");
                return true;
            }
            for (String c : dev.lull.optsupport.MixinTouch.culpritsOnClass("net/minecraft/world/level/levelgen/NoiseChunk")) {
                String low = c.toLowerCase(java.util.Locale.ROOT);
                if (low.contains("byepregen") || low.contains("densitynoisechunk") || low.contains("dfc")) {
                    System.out.println("[sleep/opt] WorldgenNoiseOnceMixin not applied: another mod compiles NoiseChunk density functions (" + c.replace('\t', ' ') + ")");
                    return true;
                }
            }
        }
        return false;
    }

    private boolean sleep$decide(String targetClassName, String mixinClassName) {
        String simple = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        boolean on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt." + simple);
        if (simple.startsWith("AtlasDouble") || simple.equals("AtlasIdAccessor")) on = Boolean.getBoolean("lab.atlasDouble");   // (lab, 11-20: the double atlas)
        // helpers that belong to a feature flag
        if (simple.equals("EntitySectionIterMixin") || simple.equals("ClassInstanceMultiMapAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.EntitySectionScanMixin")
                    || Boolean.getBoolean("lab.opt.EntitySectionIndexMixin");
        if (simple.equals("EntitySectionKeyMixin") || simple.equals("EntityCallbackAccessor") || simple.equals("EntityBoxIndexMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.EntitySectionIndexMixin");
        if (simple.equals("NeighborReactStateMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NeighborReactMixin");
        if (simple.startsWith("AllocTrim"))   // one feature: temporary objects of hot paths reused (AllocTrim)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.AllocTrim");
        if (simple.startsWith("LightSnapshot"))   // one feature: light snapshots as base + delta (LightSnapshot)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.LightSnapshotMixin");
        if (simple.startsWith("ChunkIo"))   // one feature: encode on the pool, batched region writes (notes/38)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkIo");
        if (simple.equals("StoredRingMixin"))   // early proto chunks held as records: released into ChunkIo's pending entries (notes/85)
            on = (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.StoredRingMixin"))
                    && (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkIo"));
        if (simple.startsWith("JobSite"))   // one feature: brains' job sites counted, PoiCompetitorScan's walk skipped when alone
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.JobSiteIndex");
        if (simple.startsWith("RenderThread"))   // the render thread's hooks (RenderThread)
            on = Boolean.getBoolean("lab.opt.RenderThreadMixin");
        if (simple.equals("RenderThreadModelDataMixin"))   // (shared with the frame thread)
            on = Boolean.getBoolean("lab.opt.RenderThreadMixin") || Boolean.getBoolean("lab.opt.FrameThreadMixin");
        if (simple.startsWith("LeafCull"))   // no faces deep inside a canopy (LeafCull)
            on = Integer.getInteger("lab.leaves.cull", 0) > 0;
        if (simple.equals("HalfCloudsMixin"))   // the clouds at half resolution (HalfClouds)
            on = Boolean.getBoolean("lab.clouds.half");
        if (simple.equals("EntityDrawFramesMixin"))   // two fields on Entity for ParallelRender's drains (inert unless it runs)
            on = true;
        if (simple.equals("ParallelAnimationMixin"))   // models animated on several threads: a scratch vector each, the clock read in one step
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParallelEntitiesMixin") || Boolean.getBoolean("lab.opt.FrameThreadMixin");
        if (simple.equals("TickPosesAnimationMixin"))   // tick poses: renders that move their entity's animation clock
            on = Boolean.getBoolean("lab.prender.tickPoses");
        if (simple.equals("ViewAreaStripsMixin"))   // repositionCamera visits the moved columns only
            on = Boolean.getBoolean("lab.viewAreaStrips");
        if (simple.equals("MeshThreadsMixin"))   // at most lab.meshThreads section meshes at once
            on = Integer.getInteger("lab.meshThreads", 0) > 0;
        if (simple.startsWith("MeshMemo"))   // a section with its mesh's inputs is not meshed again (MeshMemo)
            on = Boolean.getBoolean("lab.meshMemo");
        if (simple.startsWith("TintBlend"))   // biome blending by running sums (TintBlend)
            on = Boolean.getBoolean("lab.tintBlend");
        if (simple.startsWith("ChunkChurn"))   // chunks received / forgotten / meshed in the window (measuring)
            on = Boolean.getBoolean("lab.chunkChurn");
        if (simple.startsWith("FrameProfile"))   // the frame thread's frame by profiler sections (measuring)
            on = Boolean.getBoolean("lab.frameProfile");
        if (simple.equals("FrameProfileServerMixin"))   // the server thread's tick by profiler sections (measuring)
            on = Boolean.getBoolean("lab.serverProfile");
        if (simple.startsWith("FrameThread"))   // the frame thread's hooks (FrameThread)
            on = Boolean.getBoolean("lab.opt.FrameThreadMixin");
        if (simple.startsWith("GlWorker"))   // the GL worker's hooks (GlWorker)
            on = Boolean.getBoolean("lab.glWorker");
        if (simple.equals("WriteBarrierMixin"))   // the write barrier of mob parts (WriteBarrier, WB)
            on = Boolean.getBoolean("lab.opt.WriteBarrier");
        if (simple.startsWith("OffThreadEntity"))   // one feature: entities added from another thread go where they belong
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.OffThreadEntity");
        if (simple.startsWith("VoxelStream") || simple.startsWith("VoxelLod")) on = Boolean.getBoolean("lab.voxel.stream");   // the GPU terrain (notes/61, 68)
        if (simple.startsWith("GpuAnim"))   // one feature: animated sprites' frames copied on the GPU (the ring for interpolated ones: lab.gpuAnim.pbo)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.GpuAnim");
        if (simple.startsWith("MoveMemo"))   // one feature: an unchanged move of a living entity skipped
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.MoveMemo");
        // mob sleep's runtime (notes/47): draws recorded, goal selectors' and attribute maps' modification counters
        boolean mobSleep = Boolean.getBoolean("lab.opt.EntitySleep") && Boolean.getBoolean("lab.sleep.components") && Boolean.getBoolean("lab.sleep.mobRuntime");
        if (simple.startsWith("MobSleep")) on = mobSleep;
        if (simple.equals("MoveMemoAttributesMixin")) on |= mobSleep;
        if (simple.equals("ChunkCacheClearMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkCacheMixin");
        if (simple.equals("SectionStorageIndexMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.PoiColumnMixin");
        if (simple.equals("BlockBehaviourInvoker") || simple.equals("ShapeCacheMixin"))   // the memo needs the static-shape flags
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ShapeCacheMixin") || Boolean.getBoolean("lab.opt.BlockCollisionMemoMixin");
        if (simple.equals("SectionModCountMixin") || simple.equals("EntityCollisionMemoMixin") || simple.equals("EntityCollideMemoMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.BlockCollisionMemoMixin");
        if (simple.equals("BlockCollisionsFastMixin"))   // the masks live in SectionModCountMixin, built from ShapeCacheMixin's shapes
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.BlockCollisionsFastMixin") && Boolean.getBoolean("lab.opt.BlockCollisionMemoMixin");
        if (simple.equals("EntitySectionCollidableMixin") || simple.equals("EntityStorageCollidableMixin") || simple.equals("LevelEntityGetterAdapterAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.EntityCollisionSkipMixin");
        if (simple.equals("VoxelShapeAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.CubeShapeMixin");
        if (simple.equals("SignalProofStateMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SignalPathMixin");
        if (simple.equals("ChunkSectionMixin") || simple.equals("ChunkUploadMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkMultiDrawMixin");
        if (simple.equals("ChunkShaderPatchMixin"))   // the shader patch hook of both chunk multi-draw and part batching
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkMultiDrawMixin") || Boolean.getBoolean("lab.opt.PartBatchMixin");
        if (simple.equals("PartDrawMixin") || simple.equals("PartTypeMixin") || simple.equals("PartShardMixin") || simple.equals("PartFrameMixin") || simple.equals("ShaderStateShardAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.PartBatchMixin") || Boolean.getBoolean("lab.opt.ItemGpuMixin");
        if (simple.equals("ParticleGpuAccessor") || simple.equals("ParticleUvInvoker") || simple.equals("ParticleLightMemoMixin"))   // part of the particle records
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParticleGpuMixin");
        if (simple.equals("ParticleEngineAccessor"))   // the particle shape memo's measurement, parallel particles' invokers, particle records' lists
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParticleShapeMemoMixin") || Boolean.getBoolean("lab.opt.ParallelParticlesMixin")
                    || Boolean.getBoolean("lab.opt.ParticleGpuMixin");
        else if (simple.equals("EntityShapeMemoMixin"))   // part of the tick shape memo (its measurement, the entity tick)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParticleShapeMemoMixin");
        if (simple.startsWith("TrackPar"))   // the tracker's sendChanges on the pool (TrackPar, lab)
            on = Boolean.getBoolean("lab.opt.TrackParMixin");
        if (simple.startsWith("ServerParallelItems") && !simple.equals("ServerParallelItemsMixin"))   // parts of the server's parallel item runs (lab)
            on = Boolean.getBoolean("lab.opt.ServerParallelItemsMixin");
        if (simple.equals("ParallelEntitiesFrameBufferGuardMixin"))   // (issue #11: a job writing into the frame's own buffers is refused)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParallelEntitiesMixin");
        if (simple.startsWith("ParallelEntityTicks") && !simple.equals("ParallelEntityTicksMixin"))   // parts of the parallel entity runs
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParallelEntityTicksMixin")
                    || simple.equals("ParallelEntityTicksMoveMixin") && Boolean.getBoolean("lab.opt.ServerParallelItemsMixin");   // (its deferral serves the server's runs too)
        if (simple.equals("NeighbourWakeMixin"))   // part of ObservedModSleep (no cost without it)
            on = Boolean.getBoolean("lab.sleep.ObservedModSleep");
        if (simple.equals("QuadGpuMixin"))   // draws through PartBatch's item queues, shader patch and draw hooks
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.QuadGpuMixin") && Boolean.getBoolean("lab.opt.PartBatchMixin");
        if (simple.equals("ItemGpuMixin"))   // draws through PartBatch's queues, shader patch and draw hooks
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ItemGpuMixin") && Boolean.getBoolean("lab.opt.PartBatchMixin");
        if (simple.equals("CompositeRenderTypeAccessor") || simple.equals("CompositeStateAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.EntityBatchMixin");
        if (simple.equals("RenderCacheBlockEntityMixin") || simple.equals("RenderCacheClockMixin") || simple.equals("BufferBuilderAccessor") || simple.equals("BufferSourceAccessor") || simple.equals("BufferSourceListenerMixin") || simple.equals("ByteBufferBuilderAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.RenderCacheMixin");
        if (simple.equals("ChunkMultiDrawCompatMixin"))   // part of chunk multi-draw
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkMultiDrawMixin");
        if (simple.equals("ShaderSamplerNamesMixin"))   // part of the sampler cache flag
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ShaderSamplerCacheMixin");
        if (simple.equals("ParallelReloadMixin") || simple.equals("RenderCallJournalMixin") || simple.equals("TextureIdWorkerMixin") || simple.equals("TextureRegisterWorkerMixin") || simple.equals("EntityRenderDispatcherInvoker") || simple.equals("EntityRendererAccessor") || simple.equals("LevelRendererInvoker"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParallelEntitiesMixin");
        if (simple.equals("BufferBuilderAccessor") || simple.equals("BufferSourceAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.RenderCacheMixin") || Boolean.getBoolean("lab.opt.ParallelEntitiesMixin")
                    || Boolean.getBoolean("lab.opt.ParticleGpuMixin")
                    || Boolean.getBoolean("lab.opt.PartBatchMixin") || Boolean.getBoolean("lab.opt.BlockMeshMemoMixin") || Boolean.getBoolean("lab.opt.ShaderLightMixin");
        if (simple.equals("VertexSortDirectMixin") || simple.equals("MeshDataAccessor"))   // part of the radix sort flag
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.VertexSortRadixMixin");
        if (simple.equals("SectionListsMixin") || simple.equals("LevelRendererVisibleAccessor"))   // needs the multi-draw entry slots
            on = (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SectionListsMixin")) && Boolean.getBoolean("lab.opt.ChunkMultiDrawMixin");
        if (simple.equals("ClientChunkCacheBiomeMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ClientBiomeMemoMixin");
        if (simple.equals("SamplerUnitDedupeMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.UniformDedupeMixin");
        if (simple.equals("ModelPartIterMixin"))   // part of the model-part allocation flag
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ModelPartQuatMixin");
        if (simple.equals("SoundChannelAccessAccessor") || simple.equals("SoundChannelHandleAccessor"))   // part of the sound flag
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SoundNoWaitMixin");
        if (simple.equals("RenderPriorityServerMixin"))   // part of the render priority flag
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.RenderPriorityMixin");
        if (simple.equals("GrowVertexBufferMixin")) on = Boolean.getBoolean("lab.gpu.growOnly") || Boolean.getBoolean("lab.gpu.uploadRing");
        if (simple.startsWith("StallProbe")) on = Boolean.getBoolean("lab.stallProbe");
        if (simple.equals("UploadRingMixin")) on = Boolean.getBoolean("lab.gpu.uploadRing") || Boolean.getBoolean("lab.gpu.ringRecords") || Integer.getInteger("lab.gpu.framesInFlight", 0) > 0 || Boolean.getBoolean("lab.gpu.framesInFlight.auto");
        if (simple.equals("NoFrameYieldMixin")) on = Boolean.getBoolean("lab.opt.NoFrameYield");
        if (simple.equals("TaskBudgetMixin") || simple.equals("TaskQueueAccessor")) on = Boolean.getBoolean("lab.opt.TaskBudget");
        if (simple.equals("GlInboxMixin")) on = Boolean.getBoolean("lab.opt.GlInbox");
        if (simple.startsWith("TickSlice")) on = Boolean.getBoolean("lab.opt.TickSlice");
        if (simple.equals("SidesRenderThreadMixin")) on = Boolean.getBoolean("lab.opt.OnePool");
        if (simple.equals("FrustumRegionAccessor") || simple.equals("SectionNodeAccessor") || simple.equals("SectionSetMixin") || simple.equals("SectionOriginEpochMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.FrustumRegionMixin");
        // exp/frame-garbage: one flag for the per-frame garbage fixes
        if (simple.equals("Vec3FromRgbMixin") || simple.equals("OverworldFogMixin") || simple.equals("EntityCullNoAllocMixin") || simple.equals("FrustumInvoker")
                || simple.equals("ItemFrameOffsetMixin") || simple.equals("EntityLightNoAllocMixin") || simple.equals("BlockEntityCullNoAllocMixin")
                || simple.equals("UtilMemoizeMixin") || simple.equals("NameTagSkipMixin") || simple.equals("VertexNoAllocMixin")
                || simple.equals("ParticleCullNoAllocMixin") || simple.equals("ParticlePosAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.FrameGarbageMixin");
        if (simple.equals("ClientLightCallbackMixin") || simple.equals("ClientLevelLightQueueAccessor") || simple.equals("ClientLightJoinMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ClientLightAsyncMixin");
        if (simple.equals("ShaderLightCompileMixin") || simple.equals("ShaderLightMeshMixin") || simple.equals("ShaderLightChunkCacheMixin") || simple.equals("ShaderLightFrameMixin") || simple.equals("ShaderLightFluidMixin") || simple.equals("ShaderLightTranslucentMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ShaderLightMixin");
        if (simple.startsWith("WorldgenAlloc") || simple.equals("SurfaceRuleInvoker") || simple.startsWith("Xoroshiro"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenAlloc");
        if (simple.startsWith("WorldgenSkip") || simple.equals("FluidStatusAccessor") || simple.equals("NoiseChunkStateInvoker"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenSkip");
        if (simple.equals("NoiseInterpolatorAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenSkip") || Boolean.getBoolean("lab.opt.WorldgenShare");
        if (simple.startsWith("WorldgenShare"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenShare");
        // 11-21 noise allocation (lab-nalloc): the NoiseChunk halves of their flags
        if (simple.equals("WorldgenMapMemoChunkMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenMapMemoMixin") || Boolean.getBoolean("lab.opt.WorldgenShare");
        if (simple.equals("NoiseSlicePoolChunkMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NoiseSlicePoolMixin");
        // 11-21 lab-fill: the interpolator half of the lazy interpolation flag
        if (simple.equals("NoiseLazyInterpolatorMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NoiseLazyInterpMixin");
        if (simple.equals("NoiseMathWrapMixin"))   // part of the Perlin octave flag
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NoiseMathMixin");
        // the surface step's helpers belong to their feature's flag
        if (simple.equals("SurfaceBiomeCellsContextMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SurfaceBiomeCellsMixin");
        if (simple.equals("SurfaceConditionsContextMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SurfaceConditionsMixin");
        if (simple.equals("SurfacePlanContextMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SurfacePlanMixin");
        if (simple.equals("WorldgenAllocPlacementMixin") || simple.equals("WorldgenAllocJointMixin"))   // FEATURES: not yet verified
            on = Boolean.getBoolean("lab.opt.WorldgenFeatureAlloc");
        if (simple.equals("PlacementFilterInvoker") || simple.equals("RepeatingPlacementInvoker") || simple.equals("HeightRangePlacementAccessor")
                || simple.equals("RandomOffsetPlacementAccessor") || simple.equals("HeightmapPlacementAccessor") || simple.equals("EnvironmentScanPlacementAccessor"))
            on = Boolean.getBoolean("lab.opt.WorldgenFeatureAlloc");   // PlacementWalk's views of the modifiers
        if (simple.equals("HeightmapsChunkAccessor") || simple.equals("HeightmapDataAccessor"))   // OreScan's views of the heightmaps
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenOreScanMixin");
        if (simple.equals("ShapeFullMemoShapeMixin"))   // the slot of ShapeFullMemoMixin's answer
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ShapeFullMemoMixin");
        if (simple.equals("WorldgenReactorMixin") || simple.startsWith("Reactor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.WorldgenReactor");
        if (simple.startsWith("GenGraph")) on = Boolean.getBoolean("lab.opt.GenGraph");
        if (simple.startsWith("LightDirect")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.LightDirect");   // light tasks past the sorter (notes/84)
        if (simple.startsWith("LightPar")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.LightPar");   // parallel increase pass (notes/84)
        if (simple.equals("WorldgenReactorMixin") && Boolean.getBoolean("lab.opt.GenGraph")) on = false;   // the graph replaces its runGenerationTask
        if (simple.startsWith("MainReactor") || simple.equals("EventLoopQueueAccessor") || simple.equals("ChunkCacheExecutorAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.MainReactor");
        if (simple.startsWith("MainReactorScout")) on = Boolean.getBoolean("lab.reactor.scout");   // measurement only
        if (simple.startsWith("EarlyAnswers"))   // (lab, notes/92: the decoupled server's first exact part)
            on = Boolean.getBoolean("lab.opt.EarlyAnswers");
        if (simple.startsWith("StallHeartbeat"))   // (lab, notes/92: players kept through a long stall)
            on = Boolean.getBoolean("lab.opt.StallHeartbeat");
        if (simple.startsWith("LagFairMove"))   // (lab, notes/92: a declared non-exact option, never in the defaults)
            on = Boolean.getBoolean("lab.opt.LagFairMove");
        if (simple.startsWith("ChunkHopsInTick"))   // (lab, notes/92: chunk loading's main-thread steps inside a slow tick)
            on = Boolean.getBoolean("lab.opt.ChunkHopsInTick");
        if (simple.startsWith("TicketNearFirst"))   // (lab, notes/93: the player-ticket throttler near a player's way first)
            on = Boolean.getBoolean("lab.opt.TicketNearFirst");
        if (simple.startsWith("MainDirect"))   // (lab, notes/93: main-thread chunk tasks without the sorter round trips)
            on = Boolean.getBoolean("lab.opt.MainDirect");
        if (simple.startsWith("TicketReleaseEager"))   // (lab, notes/93: throttler releases set up in every pass)
            on = Boolean.getBoolean("lab.opt.TicketReleaseEager");
        if (simple.startsWith("TicketReleaseAtFull"))   // (lab, notes/93: a throttler slot freed at FULL)
            on = Boolean.getBoolean("lab.opt.TicketReleaseAtFull");
        if (simple.startsWith("NetReactor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NetReactor");
        if (simple.equals("NetOrderVerifyMixin"))   // measurement only (optsupport/NetOrderVerify), on NetReactor's batches
            on = (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NetReactor")) && Boolean.getBoolean("lab.opt.NetOrderVerify");
        if (simple.equals("NetReactorWaitMixin"))   // MainReactor's waitForTasks overwrite flushes by itself
            on = on && !(Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.MainReactor"));
        if (simple.equals("StructurePlaceLockMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ParallelWorldgenMixin");
        if (simple.equals("PostProcessVerifyMixin")) on = Boolean.getBoolean("lab.postprocess.verify");   // measurement only
        if (simple.equals("LightRecipeVerifyMixin")) on = Boolean.getBoolean("lab.lightrecipe.verify");   // measurement only
        if (simple.startsWith("LightScout")) on = Boolean.getBoolean("lab.lightscout");   // measurement only
        if (simple.startsWith("GenScout")) on = Boolean.getBoolean("lab.genscout");   // measurement only
        if (simple.startsWith("PipeScout")) on = Boolean.getBoolean("lab.pipescout");   // measurement only (optsupport/PipeScout)
        if (simple.startsWith("ChunkSendPar")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkSendPar");   // optsupport/ChunkSendPar
        if (simple.startsWith("TrackDeliver")) on = (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.TrackDeliver"))
                && (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NetReactor"));   // optsupport/TrackDeliver (on NetReactor's batches)
        if (simple.equals("PipeScoutNetMixin") && Boolean.getBoolean("lab.opt.TrackDeliver")) on = false;   // (its inject into the send TrackDeliver overwrites)
        if (simple.startsWith("TrackIndex")) on = (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.TrackFast")) && Boolean.getBoolean("lab.opt.TrackIndex");   // optsupport/TrackIndex
        if (simple.startsWith("TrackFast")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.TrackFast");   // optsupport/TrackFast
        if (simple.equals("LightTimingMixin")) on = Boolean.getBoolean("lab.lighttime");   // measurement only
        if (simple.startsWith("Scout") && simple.endsWith("Mixin"))   // measurement only, never with lab.opt.all
            on = Boolean.getBoolean("lab.scout");
        if (simple.startsWith("SaveDirect"))   // palettes without the codec machinery (optsupport/SavePalettes)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SaveDirect");
        if (simple.startsWith("SaveTicks"))   // tick lists of deferred saves made on the pool (optsupport/SaveWrite, with SaveWriteMixin)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SaveTicks");
        if (simple.startsWith("SaveStreams"))   // chunk records encoded through per-thread streams (optsupport/SaveStreams)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.SaveStreams");
        if (simple.startsWith("ParallelBeSave"))   // block entities' tags of a saved chunk made on the pool (ParallelBeSave, notes/88)
            on = Boolean.getBoolean("lab.opt.ParallelBeSave") || simple.equals("ParallelBeSaveMixin") && Boolean.getBoolean("lab.save.stats");
        if (simple.equals("LabPoolsExitMixin")) on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.LabPoolsMixin");   // (notes/88)
        if (simple.startsWith("EagerSaveScan"))   // the eager-save walk over accessible holders only (EagerSaveScan, notes/88)
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.EagerSaveScan");
        if (simple.equals("SaveTraceMixin")) on = Boolean.getBoolean("lab.save.stats");   // measurement only (notes/88)
        if (simple.equals("SaveCooldownMixin")) on = System.getProperty("lab.save.cooldown") != null;   // option: eager-save cooldown (notes/88)
        if (simple.equals("AsyncChunkSaveEncodeMixin") || simple.equals("AsyncChunkSaveStorageMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.AsyncChunkSaveMixin");
        if (simple.equals("ChunkTickMemoChunkMixin") || simple.equals("ChunkTickMemoEpochMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.ChunkTickMemoMixin");
        if (simple.equals("BlockMeshDirtyMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.BlockMeshMemoMixin");
        if (simple.equals("PoseAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.PoseStackPoolMixin");
        if (simple.equals("AmbientChunksMixin"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.AmbientParticleSkipMixin");
        if (simple.equals("LevelNeighborUpdaterAccessor"))
            on = Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.NeighborNotifySkipMixin");
        // both replace Util's pools: LabPools wins when both are requested
        if (on && simple.equals("PersistentPoolsMixin")
                && (Boolean.getBoolean("lab.opt.all") || Boolean.getBoolean("lab.opt.LabPoolsMixin"))) on = false;
        // A/B of the client-side ones with the server-side ones on: -Dlab.opt.noClient=true
        // an accessor / invoker mixin only opens fields and methods, it changes nothing: on whenever any part is,
        // since support code of several parts reaches it (EntityBatch.commutes from PartBatch and the render cache:
        // with EntityBatch off, or given way, loading its accessors crashed the first entity drawn)
        if (!on && sleep$accessorOnly(mixinClassName) && sleep$anyOn()) on = true;
        if (on && Boolean.getBoolean("lab.opt.noClient") && (simple.startsWith("Section") && simple.contains("Layer") || simple.startsWith("Ambient") || simple.startsWith("Shader") || simple.startsWith("ClientEventSite") || simple.startsWith("Pose") || simple.startsWith("BulkData") || simple.startsWith("VertexSort") || simple.startsWith("EntityBatch") || simple.startsWith("RenderCache") || simple.startsWith("Parallel") || simple.startsWith("Part") || simple.startsWith("ShaderStateShard") || simple.startsWith("MeshData") || simple.startsWith("SectionLists") || simple.startsWith("ClientBiome") || simple.startsWith("UniformDedupe") || simple.startsWith("SamplerUnit") || simple.startsWith("ModelPartQuat") || simple.startsWith("ModelPartIter") || simple.startsWith("CubicSampler") || simple.startsWith("OverworldFog") || simple.startsWith("EntityCullNoAlloc") || simple.startsWith("FrustumInvoker") || simple.startsWith("ItemFrameOffset") || simple.startsWith("ClientLight") || simple.startsWith("BlockMesh") || simple.startsWith("ClientLevelLightQueue") || simple.startsWith("EntityLightNoAlloc") || simple.startsWith("BlockEntityCullNoAlloc") || simple.startsWith("ClientChunkCacheBiome") || simple.startsWith("LevelRendererVisible") || simple.startsWith("EntityRender") || simple.startsWith("LevelRendererInvoker") || simple.startsWith("BufferBuilder") || simple.startsWith("BufferSource") || simple.startsWith("Composite") || simple.startsWith("Chunk") && !simple.startsWith("ChunkCache"))) on = false;
        if (on && simple.equals("CondWakeMixin")) {
            // tell() skips the wake-up unless the thread said it is parking: every wait for tasks must say so, also the
            // ones that override BlockableEventLoop.waitForTasks (ModernFix's MinecraftServer one). They are reached
            // only from the late extension; without it a skipped wake-up could cost a whole tick: CondWake stays off
            if (!dev.lull.optsupport.LateEventSites.register()) {
                System.out.println("[sleep/opt] CondWakeMixin off: overrides of waitForTasks cannot be hooked (Mixin's extensions out of reach)");
                return false;
            }
            if (!dev.lull.optsupport.OverrideHooks.any())
                dev.lull.optsupport.OverrideHooks.add("CondWake", "net/minecraft/util/thread/BlockableEventLoop", Set.of("waitForTasks", "m_5667_"), "()V",
                        "dev/lull/optsupport/WakeFlags.arm", "dev/lull/optsupport/WakeFlags.disarm");
        }
        if (on) {
            System.out.println("[sleep/opt] applying " + simple + " -> " + targetClassName);
        }
        return on;
    }

    private static Boolean anyOn;
    private static final java.util.Map<String, Boolean> ACCESSOR_ONLY = new java.util.concurrent.ConcurrentHashMap<>();

    /** some lab.opt flag is on (the engine is not in its vanilla mode) */
    private static boolean sleep$anyOn() {
        if (anyOn == null) {
            boolean any = false;
            for (String k : System.getProperties().stringPropertyNames())
                if (k.startsWith("lab.opt.") && "true".equals(System.getProperty(k)) && !k.equals("lab.opt.defaults")) any = true;
            anyOn = any;
        }
        return anyOn;
    }

    /** an interface mixin whose every method is an @Accessor or @Invoker */
    private static boolean sleep$accessorOnly(String mixinClassName) {
        return ACCESSOR_ONLY.computeIfAbsent(mixinClassName, n -> {
            try {
                ClassNode cn = org.spongepowered.asm.service.MixinService.getService().getBytecodeProvider().getClassNode(n);
                if ((cn.access & org.objectweb.asm.Opcodes.ACC_INTERFACE) == 0 || cn.methods.isEmpty()) return false;
                for (org.objectweb.asm.tree.MethodNode m : cn.methods) {
                    boolean ok = false;
                    for (List<org.objectweb.asm.tree.AnnotationNode> l : java.util.Arrays.asList(m.visibleAnnotations, m.invisibleAnnotations))
                        if (l != null) for (org.objectweb.asm.tree.AnnotationNode a : l)
                            if (a.desc.equals("Lorg/spongepowered/asm/mixin/gen/Accessor;") || a.desc.equals("Lorg/spongepowered/asm/mixin/gen/Invoker;")) ok = true;
                    if (!ok) return false;
                }
                return true;
            } catch (Throwable t) {
                return false;
            }
        });
    }

    /**
     * {@code -Dlab.opt.universal=true}: every universal, exactness-checked optimisation at once (not the sleep engine,
     * not the experimental worldgen/pool ones). Expanded into the individual flags before any of them is read.
     */
    static final String[] UNIVERSAL = {"TickMemoMixin", "ChunkCacheMixin", "EntitySectionScanMixin", "EntitySectionIndexMixin",
            "NeighborNotifySkipMixin", "NeoForgeBusMixin", "NeighborReactMixin", "TagCacheMixin", "BrainFlatMixin", "PoiColumnMixin", "EntityCollisionSkipMixin", "BlockCollisionMemoMixin", "EventSiteMixin", "NeighborQueueMixin", "SignalPathMixin", "CubeShapeMixin", "FluidSpreadMixin", "TickSchedulerMixin",
            // client side (applied on the physical client only): event sites, measured -22 % client tick time with the
            // client-thread collision memo (OwnerThread)
            "ClientEventSiteMixin",
            // sampler locations from updateLocations + sampler names made once: entity scene 64 -> 127 fps
            "ShaderSamplerCacheMixin",
            // translucent quad sort: same floats, stable radix sort (0 mismatches over 63 M quads): entity scene +6 %
            "VertexSortRadixMixin",
            // immediate draws batched per commuting render type (497 -> 12 draws per frame on the entity scene, frame
            // hash identical): +4 % in two pairs; the render types are judged by their state, so mod types too
            "EntityBatchMixin"};
    // client side, exact but no measurable fps effect (3 steady A/B pairs): opt-in only
    //   -Dlab.opt.SectionLayerMaskMixin / AmbientParticleSkipMixin

    @Override
    public void onLoad(String mixinPackage) {
        dev.lull.optsupport.LateEventSites.register();
        dev.lull.RunCapture.register();   // entity classes as Mixin left them: the analyses need no second pass (no lock)
        if (Boolean.getBoolean("lab.opt.universal")) {
            // -Dlab.opt.except=A,B: universal without those (A/B of one part)
            java.util.Set<String> except = new java.util.HashSet<>(java.util.Arrays.asList(System.getProperty("lab.opt.except", "").split(",")));
            // a flag set off (a launch flag, the settings screen's config/sleepium.properties) stays off
            for (String f : UNIVERSAL) if (!except.contains(f) && !"false".equals(System.getProperty("lab.opt." + f))) System.setProperty("lab.opt." + f, "true");
            System.out.println("[sleep/opt] lab.opt.universal: " + String.join(", ", UNIVERSAL));
        }
        // the worldgen reactor removes the worldgen actor; FEATURES of neighbouring chunks are then kept apart only by
        // ParallelGen's 3x3 claims (ParallelWorldgenMixin): without them two chunks' features write one section at once
        if (Boolean.getBoolean("lab.opt.GenGraph") && !Boolean.getBoolean("lab.opt.WorldgenReactor")) {   // the reactor's chunk-load, FULL and gate helpers
            System.setProperty("lab.opt.WorldgenReactor", "true");
            System.out.println("[sleep/opt] lab.opt.GenGraph uses WorldgenReactor's helpers (its runGenerationTask stays off): turned on");
        }
        if (Boolean.getBoolean("lab.opt.WorldgenReactor") && !Boolean.getBoolean("lab.opt.ParallelWorldgenMixin") && !Boolean.getBoolean("lab.opt.all")) {
            System.setProperty("lab.opt.ParallelWorldgenMixin", "true");
            System.out.println("[sleep/opt] lab.opt.WorldgenReactor needs ParallelWorldgenMixin (its FEATURES claims): turned on");
        }
        dev.lull.optsupport.MixinYield.prepass(mixinPackage, this::sleep$decide);   // rules asking ours to win: before any config is prepared
    }
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if ((mixinClassName.endsWith(".EventSiteMixin") || mixinClassName.endsWith(".ClientEventSiteMixin"))
                && !dev.lull.optsupport.LateEventSites.mark(targetClass.name))   // (at the end of the class' transformation)
            dev.lull.optsupport.EventSiteTransformer.transform(targetClass, false, null);
        if (mixinClassName.endsWith(".WriteBarrierMixin"))
            dev.lull.optsupport.sleep.WriteBarrier.transform(targetClass);
        dev.lull.optsupport.HookFlags.applied(mixinClassName);   // (the parallel runs' guards: HookFlags)
        if (mixinClassName.endsWith(".WorldgenAllocAp2Mixin"))
            dev.lull.optsupport.ScratchArrays.transform(targetClass);
        if (mixinClassName.endsWith(".AllocTrimPackMixin"))
            dev.lull.optsupport.AllocTrim.transformPack(targetClass);
        if (mixinClassName.endsWith(".VertexSortRadixMixin"))
            dev.lull.optsupport.QuadSort.transform(targetClass);
    }
}
