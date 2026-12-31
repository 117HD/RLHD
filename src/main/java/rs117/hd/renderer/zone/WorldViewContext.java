package rs117.hd.renderer.zone;

import com.google.inject.Injector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import javax.annotation.Nullable;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.client.callback.ClientThread;
import rs117.hd.HdPlugin;
import rs117.hd.opengl.uniforms.UBOWorldViews;
import rs117.hd.opengl.uniforms.UBOWorldViews.WorldViewStruct;
import rs117.hd.utils.Camera;
import rs117.hd.utils.CommandBuffer;
import rs117.hd.utils.DestructibleHandler;
import rs117.hd.utils.Mat4;
import rs117.hd.utils.collections.IntHashSet;
import rs117.hd.utils.collections.PrimitiveIntArray;
import rs117.hd.utils.jobs.JobGroup;

import static rs117.hd.renderer.zone.FrameContext.VAO_COUNT;
import static rs117.hd.renderer.zone.SceneManager.NUM_ZONES;
import static rs117.hd.utils.MathUtils.*;
import static rs117.hd.utils.collections.Util.quickSort;

@Slf4j
public class WorldViewContext {
	@Inject
	private Injector injector;

	@Inject
	private ClientThread clientThread;

	@Inject
	private HdPlugin plugin;

	@Inject
	private ZoneRenderer zoneRenderer;

	@Inject
	private SceneManager sceneManager;

	public ZoneSceneContext sceneContext;
	public boolean isLoading = true;
	public boolean isSquashed;
	@Nullable
	public float[] projection;

	final int worldViewId;
	final int sizeX, sizeZ;
	@Nullable
	WorldViewStruct uboWorldViewStruct;

	private final float[] lastProjection = Mat4.zero();
	private final int[] lastOrigin = new int[3];
	private int lastOrientation;

	Zone[][] zones;

	// The scene's unmodified level range, before any fading levels are trimmed away
	int baseMinLevel, baseMaxLevel;
	// The effective level range and hidden roof ids, after fading levels/roofs have been culled
	int minLevel, level, maxLevel;
	final IntHashSet hideRoofIds = new IntHashSet();

	private final Comparator<Zone> alphaSortComparator = Comparator.comparingInt((Zone z) -> z.dist).reversed();
	private final List<Zone> alphaZones = new ArrayList<>();

	private final PrimitiveIntArray[] dynamicDrawIndices = new PrimitiveIntArray[VAO_COUNT];
	private final boolean[] dynamicDrawIndicesSorted = new boolean[VAO_COUNT];

	CommandBuffer vaoSceneCmd;
	CommandBuffer vaoDirectionalCmd;

	public long loadTime;
	public long uploadTime;
	public long sceneSwapTime;

	final JobGroup<ZoneUploadJob> sceneLoadGroup = new JobGroup<>(true, true);
	final JobGroup<ZoneUploadJob> streamingGroup = new JobGroup<>(false, false);
	final JobGroup<ZoneUploadJob> invalidationGroup = new JobGroup<>(true, false);

	WorldViewContext(
		@Nullable WorldView worldView,
		@Nullable ZoneSceneContext sceneContext,
		UBOWorldViews uboWorldViews
	) {
		this.worldViewId = worldView == null ? WorldView.TOPLEVEL : worldView.getId();
		this.sceneContext = sceneContext;
		if (sceneContext != null)
			sceneContext.worldViewContext = this;
		this.sizeX = worldView == null ? NUM_ZONES : worldView.getSizeX() >> 3;
		this.sizeZ = worldView == null ? NUM_ZONES : worldView.getSizeY() >> 3;
		if (worldView != null)
			uboWorldViewStruct = uboWorldViews.acquire();
		zones = new Zone[sizeX][sizeZ];
		for (int i = 0; i < VAO_COUNT; i++)
			dynamicDrawIndices[i] = new PrimitiveIntArray();
	}

	public void initialize(Injector injector) {
		injector.injectMembers(this);

		vaoSceneCmd = new CommandBuffer("WorldViewScene");
		vaoDirectionalCmd = new CommandBuffer("WorldViewDirectional");

		for (int x = 0; x < sizeX; ++x)
			for (int z = 0; z < sizeZ; ++z)
				zones[x][z] = injector.getInstance(Zone.class);
	}

	void updateProjection(WorldView topLevel) {
		// Update WorldView projection, or estimate its trajectory when off-screen, if possible
		if (worldViewId == WorldView.TOPLEVEL)
			return;

		var worldEntity = topLevel.worldEntities().byIndex(worldViewId);
		isSquashed = worldEntity != null && worldEntity.isHiddenForOverlap();
		if (worldEntity == null) {
			projection = null;
			return;
		}

		var worldView = worldEntity.getWorldView();
		if (worldView.getMainWorldProjection() instanceof FloatProjection) {
			if (projection == null)
				projection = new float[16];
			copyTo(projection, ((FloatProjection) worldView.getMainWorldProjection()).getProjection());
			copyTo(lastProjection, projection);
			var origin = worldEntity.getLocalLocation();
			lastOrigin[0] = origin.getX();
			lastOrigin[1] = topLevel.getTileHeight(origin.getX(), origin.getY(), topLevel.getPlane());
			lastOrigin[2] = origin.getY();
			lastOrientation = worldEntity.getOrientation();
		} else if (projection != null) {
			// Approximate the WorldView's projection based on the WorldEntity's position & orientation
			var origin = worldEntity.getLocalLocation();
			float angle = (worldEntity.getOrientation() - lastOrientation) * JAU_TO_RAD;
			float sin = sin(angle);
			float cos = cos(angle);
			copyTo(projection, lastProjection);
			for (int i = 0; i < 16; i += 4) {
				float x = lastProjection[i];
				float z = lastProjection[i + 2];
				if (i == 12) {
					x -= lastOrigin[0];
					z -= lastOrigin[2];
				}
				projection[i] = cos * x + sin * z;
				projection[i + 2] = -sin * x + cos * z;
			}
			projection[12] += origin.getX();
			projection[13] += topLevel.getTileHeight(origin.getX(), origin.getY(), topLevel.getPlane()) - lastOrigin[1];
			projection[14] += origin.getY();
		}

		if (uboWorldViewStruct != null) {
			if (projection != null)
				uboWorldViewStruct.projection.set(projection);

			Scene scene = worldView.getScene();
			if (scene != null) {
				uboWorldViewStruct.tint.set(
					scene.getOverrideHue(), scene.getOverrideSaturation(),
					scene.getOverrideLuminance(), scene.getOverrideAmount()
				);
			} else {
				uboWorldViewStruct.tint.set(0, 0, 0, 0);
			}
		}
	}

	void sortStaticAlphaModels(Camera camera) {
		alphaZones.clear();

		final int offset = sceneContext.sceneOffset >> 3;
		final int camPosX = (int) camera.getPositionX();
		final int camPosZ = (int) camera.getPositionZ();
		for (int zx = 0; zx < sizeX; zx++) {
			for (int zz = 0; zz < sizeZ; zz++) {
				final Zone z = zones[zx][zz];
				if (z.alphaModels.isEmpty() || (worldViewId == WorldView.TOPLEVEL && !z.inSceneFrustum))
					continue;

				final int dx = camPosX - ((zx - offset) << 10);
				final int dz = camPosZ - ((zz - offset) << 10);
				z.dist = dx * dx + dz * dz;
				alphaZones.add(z);
			}
		}

		if (!alphaZones.isEmpty()) {
			quickSort(alphaZones, alphaSortComparator);
			for (int i = 0; i < alphaZones.size(); i++)
				alphaZones.get(i).alphaStaticModelSort(camera);
		}
	}

	void resetDrawIndices() {
		for (int i = 0; i < VAO_COUNT; i++)
			dynamicDrawIndices[i].reset();
		Arrays.fill(dynamicDrawIndicesSorted, true);
	}

	private synchronized void trackDrawIndex(DynamicModelVAO.View view, int type) {
		final PrimitiveIntArray indices = dynamicDrawIndices[type];
		final int index = view.getDrawIdx();
		if (indices.length > 0 && indices.array[indices.length - 1] > index)
			dynamicDrawIndicesSorted[type] = false;
		indices.ensureCapacity(1).put(index);
	}

	DynamicModelVAO.View beginDraw(int type, int faces) {
		FrameContext ctx = zoneRenderer.frameContext();
		DynamicModelVAO.View view = ctx.dynamicModelVaos[type].beginDraw(faces);
		trackDrawIndex(view, type);
		return view;
	}

	DynamicModelVAO.View beginDraw(int type, int playerDrawIndex, int faces) {
		FrameContext ctx = zoneRenderer.frameContext();
		DynamicModelVAO.View view = ctx.dynamicModelVaos[type].beginDraw(playerDrawIndex, faces);
		trackDrawIndex(view, type);
		return view;
	}

	synchronized void drawAll(int type, CommandBuffer cmd) {
		final PrimitiveIntArray indices = dynamicDrawIndices[type];
		// Worker completion order can differ from submission order, and other views can reserve draws in between.
		if (!dynamicDrawIndicesSorted[type]) {
			Arrays.sort(indices.array, 0, indices.length);
			dynamicDrawIndicesSorted[type] = true;
		}
		FrameContext ctx = zoneRenderer.frameContext();
		ctx.dynamicModelVaos[type].draw(cmd, indices.array, indices.length);
	}

	void handleZoneSwap(int zx, int zz) {
		Zone curZone = zones[zx][zz];
		ZoneUploadJob uploadTask = curZone.uploadJob;
		if (uploadTask == null)
			return;

		if (uploadTask.isDone()) {
			curZone.uploadJob = null;
			if (uploadTask.ranToCompletion() && !uploadTask.wasCancelled()) {
				Zone uploadedZone = uploadTask.zoneBeingUploaded;
				if (uploadedZone == null) {
					log.error(
						"Completed zone upload job [{}] has already been released: [{}-{},{}]",
						uploadTask.hashCode(),
						worldViewId,
						zx,
						zz
					);
					curZone.rebuild = true;
					return;
				}
				log.trace("swapping zone({}): [{}-{},{}]", uploadedZone.hashCode(), worldViewId, zx, zz);

				Zone prevZone = curZone;
				// Swap the zone out with the one we just uploaded
				zones[zx][zz] = curZone = uploadedZone;
				clientThread.invoke(curZone::unmap);

				if (prevZone != curZone) {
					curZone.inSceneFrustum = prevZone.inSceneFrustum;
					curZone.inShadowFrustum = prevZone.inShadowFrustum;
					if (prevZone.fade != null) {
						curZone.fade = prevZone.fade;
						curZone.fade.zone = curZone;
					}

					DestructibleHandler.queueDestruction(prevZone);
				}

				sceneContext.animatedDynamicObjectIds.addAll(curZone.animatedDynamicObjectIds);
			} else if (uploadTask.wasCancelled() && !curZone.cull) {
				boolean shouldRetry = uploadTask.encounteredError() && curZone.isFirstLoadingAttempt;
				if (shouldRetry) {
					// Cache if the previous upload task encountered an error,
					// if it encounters another one the zone will be dropped to avoid constantly rebuilding
					curZone.rebuild = true;
					curZone.isFirstLoadingAttempt = false;
				} else if (uploadTask.encounteredError()) {
					log.debug(
						"Zone({}) [{}-{},{}] was cancelled due to an error, dropping to avoid constantly rebuilding",
						curZone.hashCode(),
						worldViewId,
						zx,
						zz
					);
				}
			}
			uploadTask.release();
		}
	}

	void processZoneSwaps() {
		for (int x = 0; x < sizeX; x++) {
			for (int z = 0; z < sizeZ; z++) {
				handleZoneSwap(x, z);

				final Zone zone = zones[x][z];
				if (zone.fadingAlpha <= 0)
					continue;

				zone.fadingAlpha = max(0.0f, zone.fadingAlpha - plugin.deltaTime);
				zone.setMetadata(this, sceneContext, x, z);
			}
		}
	}

	void processZoneRebuilds() {
		for (int x = 0; x < sizeX; x++) {
			for (int z = 0; z < sizeZ; z++) {
				if (zones[x][z].rebuild) {
					zones[x][z].rebuild = false;
					invalidateZone(x, z);
				}
			}
		}
	}

	void completeInvalidation() {
		if (invalidationGroup.getPendingCount() <= 0)
			return;

		invalidationGroup.complete();

		for (int x = 0; x < sizeX; x++)
			for (int z = 0; z < sizeZ; z++)
				handleZoneSwap(x, z);
	}

	void free() {
		sceneLoadGroup.cancel();
		streamingGroup.cancel();

		if (sceneContext != null) {
			sceneContext.worldViewContext = null;
			sceneContext.destroy();
		}
		sceneContext = null;

		if (uboWorldViewStruct != null)
			uboWorldViewStruct.free();
		uboWorldViewStruct = null;
		projection = null;
		isSquashed = false;

		for (int x = 0; x < sizeX; ++x)
			for (int z = 0; z < sizeZ; ++z)
				zones[x][z].destroy();

		isLoading = true;
	}

	void invalidate() {
		log.debug("invalidate all zones for worldViewId: [{}]", worldViewId);
		for (int x = 0; x < sizeX; ++x)
			for (int z = 0; z < sizeZ; ++z)
				invalidateZone(x, z);
	}

	// Synchronize creation of delayed upload jobs with zone swaps and invalidation
	synchronized void invalidateZone(int zx, int zz) {
		Zone curZone = zones[zx][zz];
		ZoneUploadJob previousUpload = curZone.uploadJob;
		if (previousUpload != null) {
			curZone.uploadJob = null;
			Zone pendingZone = previousUpload.zoneBeingUploaded;
			log.trace(
				"Invalidate Zone({}) - Cancelled upload task: [{}-{},{}] task zone({})",
				curZone.hashCode(),
				worldViewId,
				zx,
				zz,
				pendingZone.hashCode()
			);

			previousUpload.cancel();
			previousUpload.release();

			if (pendingZone != curZone)
				DestructibleHandler.destroy(pendingZone);
		}

		Zone newZone = injector.getInstance(Zone.class);
		newZone.dirty = zones[zx][zz].dirty;

		curZone.setUploadJob(ZoneUploadJob.build(this, sceneContext, newZone, false, zx, zz));
		curZone.uploadJob.queue(invalidationGroup, sceneManager.getGenerateSceneDataTask());
	}
}
