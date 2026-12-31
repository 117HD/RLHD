/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package rs117.hd.renderer.zone;

import java.nio.IntBuffer;
import javax.annotation.Nullable;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.client.callback.RenderCallbackManager;
import rs117.hd.HdPlugin;
import rs117.hd.scene.GamevalManager;
import rs117.hd.scene.MaterialManager;
import rs117.hd.scene.ModelOverrideManager;
import rs117.hd.scene.ProceduralGenerator;
import rs117.hd.scene.SceneContext;
import rs117.hd.scene.ground_materials.GroundMaterial;
import rs117.hd.scene.materials.Material;
import rs117.hd.scene.model_overrides.InheritTileColorType;
import rs117.hd.scene.model_overrides.ModelOverride;
import rs117.hd.scene.model_overrides.TzHaarRecolorType;
import rs117.hd.scene.model_overrides.UvType;
import rs117.hd.scene.tile_overrides.TileOverride;
import rs117.hd.scene.water_types.WaterType;
import rs117.hd.utils.HDUtils;
import rs117.hd.utils.ModelHash;
import rs117.hd.utils.buffer.GLMappedBufferIntWriter;
import rs117.hd.utils.buffer.GpuIntBuffer;
import rs117.hd.utils.collections.ConcurrentPool;
import rs117.hd.utils.collections.PooledArrayType;
import rs117.hd.utils.collections.PooledObjectArray;
import rs117.hd.utils.collections.PrimitiveCharArray;
import rs117.hd.utils.collections.PrimitiveIntArray;

import static net.runelite.api.Constants.*;
import static net.runelite.api.Perspective.*;
import static rs117.hd.renderer.zone.Zone.MODEL_DATA_IS_STATIC;
import static rs117.hd.renderer.zone.Zone.MODEL_DATA_NUM_INTS;
import static rs117.hd.renderer.zone.Zone.ZERO_NORMAL_OCT;
import static rs117.hd.scene.SceneContext.TILE_OVERRIDE_MAIN;
import static rs117.hd.scene.SceneContext.TILE_OVERRIDE_OVERLAY;
import static rs117.hd.scene.SceneContext.TILE_OVERRIDE_UNDERLAY;
import static rs117.hd.scene.tile_overrides.TileOverride.NONE;
import static rs117.hd.utils.HDUtils.HIDDEN_HSL;
import static rs117.hd.utils.HDUtils.UNDERWATER_HSL;
import static rs117.hd.utils.MathUtils.*;

@Slf4j
public class SceneUploader implements AutoCloseable {
	public static ConcurrentPool<SceneUploader> POOL;

	private static final short[] UP_NORMAL = { 0, -1, 0 };
	private final int[] EMPTY_NORMALS = new int[9];

	public static final float[] GEOMETRY_UVS = {
		0, 0, 0, 0,
		1, 0, 0, 0,
		0, 1, 0, 0
	};

	// subtracts the X lowest lightness levels from the formula.
	// helps keep darker colors appropriately dark
	private static final int IGNORE_LOW_LIGHTNESS = 3;
	// multiplier applied to vertex' lightness value.
	// results in greater lightening of lighter colors
	private static final float LIGHTNESS_MULTIPLIER = 3;
	// the minimum amount by which each color will be lightened
	private static final int BASE_LIGHTEN = 10;

	static {
		for (int i = 0; i < 8; i++) {
			int brightness = (int) (127 - 72 * Math.pow(i / 7f, .05));
			assert brightness == getMaxBrightness(i);
		}
	}

	@Inject
	private RenderCallbackManager renderCallbackManager;

	@Inject
	private HdPlugin plugin;

	@Inject
	public GamevalManager gamevalManager;

	@Inject
	private MaterialManager materialManager;

	@Inject
	private ModelOverrideManager modelOverrideManager;

	@Inject
	private ProceduralGenerator proceduralGenerator;

	@FunctionalInterface
	public interface OnBeforeProcessTileFunc {
		void invoke(Tile t, boolean isEstimate) throws InterruptedException;
	}

	public OnBeforeProcessTileFunc onBeforeProcessTile;

	private int basex, basez, rid, renderablePlane;

	private final PrimitiveIntArray roofIds = new PrimitiveIntArray();
	private Scene currentScene;
	private Tile[][][] tiles;
	private byte[][][] settings;
	private int[][][] roofs;
	private int[][][] tileHeights;

	private final int[] worldPos = new int[3];
	private final int[][] vertices = new int[4][3];
	private final int[] vertexKeys = new int[4];
	private final float[] workingSpace = new float[9];
	private final float[] modelUvs = new float[12];
	private final int[] modelNormals = new int[9];
	private final short[][] tileNormals = new short[4][3];

	private short[] modelVertices;
	private float[] modelProjected;
	public int tempModelAlphaFaces = 0;

	// Consecutive gap-filler triangles usually share identical face data, so reuse the last face index
	private int lastTerrainFaceIdx = -1;
	private int lastTerrainFaceColorA, lastTerrainFaceColorB, lastTerrainFaceColorC;
	private int lastTerrainFaceMaterial, lastTerrainFaceTerrainData;

	private final PooledObjectArray<ModelOverride> faceOverrides = new PooledObjectArray<>();
	private final PooledObjectArray<Material> faceMaterials = new PooledObjectArray<>();
	private final PooledObjectArray<UvType> faceUVTypes = new PooledObjectArray<>();

	private final int[] tzHaarRecolored = new int[3];
	private final float[] projected = new float[4];

	private final GpuIntBuffer zoneVboO = new GpuIntBuffer(false);
	private final GpuIntBuffer zoneVboA = new GpuIntBuffer(false);
	private final GpuIntBuffer zoneTboF = new GpuIntBuffer(false);
	private final GpuIntBuffer zoneTboM = new GpuIntBuffer(false);
	private final GpuIntBuffer zoneTboFI = new GpuIntBuffer(false);
	private final GpuIntBuffer zoneTboFIA = new GpuIntBuffer(false);

	// Lazily initialized staging buffers
	public VertexWriteCache.Collection writeCache;

	public void setScene(Scene scene) {
		if (scene == currentScene)
			return;

		currentScene = scene;
		tiles = scene.getExtendedTiles();
		settings = scene.getExtendedTileSettings();
		roofs = scene.getRoofs();
		tileHeights = scene.getTileHeights();
	}

	public void clear() {
		tiles = null;
		settings = null;
		roofs = null;
		tileHeights = null;
		currentScene = null;
		onBeforeProcessTile = null;

		PooledArrayType.SHORT.release(modelVertices);
		modelVertices = null;

		PooledArrayType.FLOAT.release(modelProjected);
		modelProjected = null;

		faceOverrides.release();
		faceMaterials.release();
		faceUVTypes.release();
	}

	private void ensureVerticesAllocated(int vertexCount) {
		modelVertices = PooledArrayType.SHORT.ensureCapacity(modelVertices, vertexCount * 3);
	}

	public void estimateZoneSize(ZoneSceneContext ctx, Zone zone, int mzx, int mzz) throws InterruptedException {
		// Initialize the zone as containing only water, until a non-water tile is found
		zone.onlyWater = true;

		for (int z = 3; z >= 0; --z) {
			for (int xoff = 0; xoff < CHUNK_SIZE; ++xoff) {
				for (int zoff = 0; zoff < CHUNK_SIZE; ++zoff) {
					Tile t = tiles[z][(mzx << 3) + xoff][(mzz << 3) + zoff];
					if (t != null) {
						if (onBeforeProcessTile != null)
							onBeforeProcessTile.invoke(t, true);
						estimateZoneTileSize(ctx, zone, t);
					}
				}
			}
		}

		// Skip gap filling for any unloaded regions by checking if they are completely empty.
		// This used to be more important when XTEAs prevented extended scene loading until the area had been visited,
		// but it can still occur for scene loads while the client is initially loading the cache.
		boolean shouldFillGaps =
			ctx.fillGaps &&
			zone.sizeO > 0 &&
			ctx.sceneBase != null &&
			(ctx.currentArea != null && ctx.currentArea.fillGaps);
		if (shouldFillGaps)
			estimateZoneGapFillers(ctx, zone, mzx, mzz);
	}

	public void uploadZone(ZoneSceneContext ctx, Zone zone, int mzx, int mzz) throws InterruptedException {
		zone.minX = zone.minZ = 0;
		zone.maxX = zone.maxZ = CHUNK_SIZE * LOCAL_TILE_SIZE;
		zone.minY = Integer.MAX_VALUE;
		zone.maxY = Integer.MIN_VALUE;

		var vb = zone.vboO != null ? zoneVboO.setBuffer(zone.vboO.mapped()) : null;
		var ab = zone.vboA != null ? zoneVboA.setBuffer(zone.vboA.mapped()) : null;
		var fb = zone.tboF != null ? zoneTboF.setBuffer(zone.tboF.mapped()) : null;
		var md = zone.tboM != null ? zoneTboM.setBuffer(zone.tboM.mapped()) : null;
		assert zone.tboF != null;

		if (zone.tboFI != null)
			zoneTboFI.setBuffer(zone.tboFI.mapped());

		if (zone.tboFIA != null)
			zoneTboFIA.setBuffer(zone.tboFIA.mapped());

		roofIds.length = 0;
		for (int level = 0; level <= 3; ++level) {
			for (int xoff = 0; xoff < CHUNK_SIZE; ++xoff) {
				for (int zoff = 0; zoff < CHUNK_SIZE; ++zoff) {
					int rid = roofs[level][(mzx << 3) + xoff][(mzz << 3) + zoff];
					if (rid > 0) {
						roofIds
							.ensureCapacity(1)
							.putUnique(rid);
					}
				}
			}
		}

		zone.rids = new int[4][roofIds.length];
		zone.roofStart = new int[4][roofIds.length];
		zone.roofEnd = new int[4][roofIds.length];

		for (int z = 0; z <= 3; ++z) {
			renderablePlane = z;

			if (z == 0) {
				uploadZoneLevel(ctx, zone, mzx, mzz, 0, false, false, true, vb, ab, fb, md);
				uploadZoneLevel(ctx, zone, mzx, mzz, 0, true, false, true, vb, ab, fb, md);
				uploadZoneLevel(ctx, zone, mzx, mzz, 1, true, false, true, vb, ab, fb, md);
				uploadZoneLevel(ctx, zone, mzx, mzz, 2, true, false, true, vb, ab, fb, md);
				uploadZoneLevel(ctx, zone, mzx, mzz, 3, true, false, true, vb, ab, fb, md);
			} else {
				uploadZoneLevel(ctx, zone, mzx, mzz, z, false, false, false, vb, ab, fb, md);
			}

			if (vb != null)
				zone.levelOffsets[z] = vb.position();
		}

		if (vb != null) {
			uploadZoneLevel(ctx, zone, mzx, mzz, 0, false, true, false, vb, ab, fb, md);
			uploadZoneLevel(ctx, zone, mzx, mzz, 0, true, true, false, vb, ab, fb, md);
			uploadZoneLevel(ctx, zone, mzx, mzz, 1, true, true, false, vb, ab, fb, md);
			uploadZoneLevel(ctx, zone, mzx, mzz, 2, true, true, false, vb, ab, fb, md);
			uploadZoneLevel(ctx, zone, mzx, mzz, 3, true, true, false, vb, ab, fb, md);
			zone.levelOffsets[Zone.LEVEL_TERRAIN] = vb.position();

			// Upload water surface tiles to be drawn after everything else
			if (zone.hasWater)
				uploadZoneWater(ctx, zone, mzx, mzz, vb, fb);
			zone.levelOffsets[Zone.LEVEL_WATER_SURFACE] = vb.position();

			if (zone.hasGapFiller)
				uploadZoneGapFillers(ctx, mzx, mzz, vb, fb);
			zone.levelOffsets[Zone.LEVEL_GAP_FILLER] = vb.position();
		}
	}

	private void uploadZoneLevel(
		ZoneSceneContext ctx,
		Zone zone,
		int mzx,
		int mzz,
		int level,
		boolean visbelow,
		boolean onlyTiles,
		boolean onlyRenderables,
		GpuIntBuffer vb,
		GpuIntBuffer ab,
		GpuIntBuffer fb,
		GpuIntBuffer md
	) throws InterruptedException {
		int ridx = 0;

		// upload the roofs and save their positions
		for (int i = 0; i < roofIds.length; ++i) {
			final int id = roofIds.array[i];
			int pos = vb != null ? vb.position() : 0;

			uploadZoneLevelRoof(ctx, zone, mzx, mzz, level, id, visbelow, onlyTiles, onlyRenderables, vb, ab, fb, md);

			int endpos = vb != null ? vb.position() : 0;

			if (endpos > pos) {
				zone.rids[level][ridx] = id;
				zone.roofStart[level][ridx] = pos;
				zone.roofEnd[level][ridx] = endpos;
				++ridx;
			}
		}

		// upload everything else
		uploadZoneLevelRoof(ctx, zone, mzx, mzz, level, 0, visbelow, onlyTiles, onlyRenderables, vb, ab, fb, md);
	}

	private void uploadZoneLevelRoof(
		ZoneSceneContext ctx,
		Zone zone,
		int mzx,
		int mzz,
		int level,
		int roofId,
		boolean visbelow,
		boolean onlyTiles,
		boolean onlyRenderables,
		GpuIntBuffer vb,
		GpuIntBuffer ab,
		GpuIntBuffer fb,
		GpuIntBuffer md
	) throws InterruptedException {
		this.basex = (mzx - (ctx.sceneOffset >> 3)) << 10;
		this.basez = (mzz - (ctx.sceneOffset >> 3)) << 10;

		for (int xoff = 0; xoff < CHUNK_SIZE; ++xoff) {
			for (int zoff = 0; zoff < CHUNK_SIZE; ++zoff) {
				int msx = (mzx << 3) + xoff;
				int msz = (mzz << 3) + zoff;

				boolean isbridge = (settings[1][msx][msz] & Constants.TILE_FLAG_BRIDGE) != 0;
				int maplevel = level;
				if (isbridge) {
					++maplevel;
				}

				boolean isvisbelow = maplevel <= 3 && (settings[maplevel][msx][msz] & Constants.TILE_FLAG_VIS_BELOW) != 0;
				int rid;
				if (isvisbelow || maplevel == 0) {
					rid = 0;
				} else {
					rid = roofs[maplevel - 1][msx][msz];
				}

				if (isvisbelow != visbelow) {
					continue;
				}

				if (rid == roofId) {
					Tile t = tiles[level][msx][msz];
					if (t != null) {
						this.rid = rid;
						if (onBeforeProcessTile != null)
							onBeforeProcessTile.invoke(t, false);
						uploadZoneTile(ctx, zone, t, false, onlyTiles, false, onlyRenderables, vb, ab, fb, md);
					}
				}
			}
		}
	}

	private void uploadZoneWater(
		ZoneSceneContext ctx,
		Zone zone,
		int mzx,
		int mzz,
		GpuIntBuffer vb,
		GpuIntBuffer fb
	) throws InterruptedException {
		this.basex = (mzx - (ctx.sceneOffset >> 3)) << 10;
		this.basez = (mzz - (ctx.sceneOffset >> 3)) << 10;

		for (int level = 0; level < MAX_Z; level++) {
			for (int xoff = 0; xoff < CHUNK_SIZE; ++xoff) {
				for (int zoff = 0; zoff < CHUNK_SIZE; ++zoff) {
					final int msx = (mzx << 3) + xoff;
					final int msz = (mzz << 3) + zoff;
					final Tile t = tiles[level][msx][msz];
					if (t == null)
						continue;

					if (onBeforeProcessTile != null)
						onBeforeProcessTile.invoke(t, false);

					uploadZoneTile(ctx, zone, t, false, true, true, false, vb, null, fb, null);
				}
			}
		}
	}

	private void estimateZoneTileSize(ZoneSceneContext ctx, Zone z, Tile t) {
		var tilePoint = t.getSceneLocation();
		ctx.sceneToWorld(tilePoint.getX(), tilePoint.getY(), t.getPlane(), worldPos);

		int tileExX = tilePoint.getX() + ctx.sceneOffset;
		int tileExY = tilePoint.getY() + ctx.sceneOffset;
		int tileZ = t.getRenderLevel();

		final boolean isTileVisBelow = (settings[tileZ][tileExX][tileExY] & TILE_FLAG_VIS_BELOW) != 0;

		SceneTilePaint paint = t.getSceneTilePaint();
		SceneTileModel model = t.getSceneTileModel();
		TileOverride override = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_MAIN);
		if ((paint != null && paint.getNeColor() != HIDDEN_HSL) || override.forced) {
			z.sizeO += 2;
			z.sizeF += 2;

			WaterType waterType = proceduralGenerator.seasonalWaterType(override, paint == null ? -1 : paint.getTexture());
			if (waterType != WaterType.NONE) {
				z.hasWater = true;
				// Since these are surface tiles, they should perhaps technically be in the alpha buffer,
				// but we'll render them in the correct order without needing face sorting,
				// so we might as well use the opaque buffer for simplicity
				z.sizeO += 2;
				z.sizeF += 2;
			} else {
				z.onlyWater = false;
			}

			boolean isDoubleSided = !isTileVisBelow && tileZ != 0 || override.doubleSidedFaces;
			if (isDoubleSided)
				z.sizeO += 2;
		} else if (model != null) {
			int len = model.getFaceX().length;
			z.sizeO += len;
			z.sizeF += len;

			var overlayOverride = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_OVERLAY);
			var underlayOverride = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_UNDERLAY);

			final int[] triangleTextures = model.getTriangleTextureId();
			boolean isFallbackWater = false;
			if (triangleTextures != null) {
				for (int textureId : triangleTextures) {
					if (textureId != -1 && proceduralGenerator.seasonalWaterType(TileOverride.NONE, textureId) != WaterType.NONE) {
						isFallbackWater = true;
						break;
					}
				}
			}
			WaterType overlayWaterType = proceduralGenerator.seasonalWaterType(overlayOverride, 0);
			WaterType underlayWaterType = proceduralGenerator.seasonalWaterType(underlayOverride, 0);
			boolean isOverlayWater = overlayWaterType != WaterType.NONE;
			boolean isUnderlayWater = underlayWaterType != WaterType.NONE;
			if (isFallbackWater || isOverlayWater || isUnderlayWater) {
				z.hasWater = true;
				z.sizeO += len;
				z.sizeF += len;
			} else {
				z.onlyWater = false;
			}

			boolean isDoubleSided = !isTileVisBelow && tileZ != 0 || overlayOverride.doubleSidedFaces || underlayOverride.doubleSidedFaces;
			if (isDoubleSided)
				z.sizeO += len;
		}

		WallObject wallObject = t.getWallObject();
		if (wallObject != null) {
			ModelOverride modelOverride = modelOverrideManager.getOverride(wallObject, worldPos);
			if (!modelOverride.hide) {
				estimateRenderableSize(z, wallObject.getRenderable1(), modelOverride);
				estimateRenderableSize(z, wallObject.getRenderable2(), modelOverride);
			}
		}

		DecorativeObject decorativeObject = t.getDecorativeObject();
		if (decorativeObject != null) {
			ModelOverride modelOverride = modelOverrideManager.getOverride(decorativeObject, worldPos);
			if (!modelOverride.hide) {
				estimateRenderableSize(z, decorativeObject.getRenderable(), modelOverride);
				estimateRenderableSize(z, decorativeObject.getRenderable2(), modelOverride);
			}
		}

		GroundObject groundObject = t.getGroundObject();
		if (groundObject != null) {
			ModelOverride modelOverride = modelOverrideManager.getOverride(groundObject, worldPos);
			if (!modelOverride.hide)
				estimateRenderableSize(z, groundObject.getRenderable(), modelOverride);
		}

		GameObject[] gameObjects = t.getGameObjects();
		for (int i = 0; i < gameObjects.length; i++) {
			final GameObject gameObject = gameObjects[i];
			if (gameObject == null || !gameObject.getSceneMinLocation().equals(t.getSceneLocation()))
				continue;

			if (ModelHash.isTemporaryObject(gameObject.getHash()))
				continue;

			ModelOverride modelOverride = modelOverrideManager.getOverride(gameObject, worldPos);
			if (modelOverride.hide)
				continue;

			estimateRenderableSize(z, gameObject.getRenderable(), modelOverride);
		}

		Tile bridge = t.getBridge();
		if (bridge != null)
			estimateZoneTileSize(ctx, z, bridge);
	}

	private void uploadZoneTile(
		ZoneSceneContext ctx,
		Zone zone,
		Tile t,
		boolean isBridge,
		boolean onlyTiles,
		boolean onlyWaterSurface,
		boolean onlyRenderables,
		GpuIntBuffer vertexBuffer,
		GpuIntBuffer alphaBuffer,
		GpuIntBuffer textureBuffer,
		GpuIntBuffer modelBuffer
	) {
		var tilePoint = t.getSceneLocation();
		int tileExX = tilePoint.getX() + ctx.sceneOffset;
		int tileExY = tilePoint.getY() + ctx.sceneOffset;
		int tileZ = t.getRenderLevel();
		ctx.sceneToWorld(tilePoint.getX(), tilePoint.getY(), t.getPlane(), worldPos);

		if (ctx.currentArea != null && !isBridge && !ctx.currentArea.containsPoint(worldPos))
			return;

		boolean drawTile = renderCallbackManager.drawTile(ctx.scene, t);

		if (drawTile && !onlyRenderables) {
			SceneTilePaint paint = t.getSceneTilePaint();
			SceneTileModel model = t.getSceneTileModel();
			TileOverride override = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_MAIN);
			if (paint != null || override.forced) {
				uploadTilePaint(
					ctx,
					zone,
					t,
					paint,
					override,
					onlyWaterSurface,
					tileExX, tileExY, tileZ,
					vertexBuffer,
					textureBuffer,
					tilePoint.getX() * 128 - basex, tilePoint.getY() * 128 - basez
				);
			} else if (model != null) {
				uploadTileModel(ctx, zone, t, model, onlyWaterSurface, tileExX, tileExY, tileZ, basex, basez, vertexBuffer, textureBuffer);
			}
		}

		if (!onlyWaterSurface && !onlyTiles)
			uploadZoneTileRenderables(ctx, zone, t, tileExX, tileExY, tileZ, vertexBuffer, alphaBuffer, textureBuffer, modelBuffer);

		Tile bridge = t.getBridge();
		if (bridge != null)
			uploadZoneTile(ctx, zone, bridge, true, onlyTiles, onlyWaterSurface, onlyRenderables, vertexBuffer, alphaBuffer, textureBuffer, modelBuffer);
	}

	private void uploadZoneTileRenderables(
		ZoneSceneContext ctx,
		Zone zone,
		Tile t,
		int tileExX, int tileExY, int tileZ,
		GpuIntBuffer vertexBuffer,
		GpuIntBuffer alphaBuffer,
		GpuIntBuffer textureBuffer,
		GpuIntBuffer modelBuffer
	) {
		WallObject wallObject = t.getWallObject();
		if (wallObject != null && renderCallbackManager.drawObject(ctx.scene, wallObject)) {
			int uuid = ModelHash.packUuid(ModelHash.TYPE_WALL_OBJECT, wallObject.getId());
			Renderable renderable1 = wallObject.getRenderable1();
			uploadZoneRenderable(
				ctx,
				zone,
				t,
				renderable1,
				uuid,
				HDUtils.convertWallObjectOrientation(wallObject.getOrientationA()),
				0,
				wallObject.getX(),
				wallObject.getZ(),
				wallObject.getY(),
				-1,
				-1,
				-1,
				-1,
				wallObject.getId(),
				tileExX, tileExY, tileZ,
				vertexBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);

			Renderable renderable2 = wallObject.getRenderable2();
			uploadZoneRenderable(
				ctx,
				zone,
				t,
				renderable2,
				uuid,
				HDUtils.convertWallObjectOrientation(wallObject.getOrientationB()),
				0,
				wallObject.getX(),
				wallObject.getZ(),
				wallObject.getY(),
				-1,
				-1,
				-1,
				-1,
				wallObject.getId(),
				tileExX, tileExY, tileZ,
				vertexBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);
		}

		DecorativeObject decorativeObject = t.getDecorativeObject();
		if (decorativeObject != null && renderCallbackManager.drawObject(ctx.scene, decorativeObject)) {
			int uuid = ModelHash.packUuid(ModelHash.TYPE_DECORATIVE_OBJECT, decorativeObject.getId());
			int preOrientation = HDUtils.getModelPreOrientation(decorativeObject.getConfig());
			Renderable renderable = decorativeObject.getRenderable();
			uploadZoneRenderable(
				ctx,
				zone,
				t,
				renderable,
				uuid,
				preOrientation,
				0,
				decorativeObject.getX() + decorativeObject.getXOffset(),
				decorativeObject.getZ(),
				decorativeObject.getY() + decorativeObject.getYOffset(),
				-1,
				-1,
				-1,
				-1,
				decorativeObject.getId(),
				tileExX, tileExY, tileZ,
				vertexBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);

			Renderable renderable2 = decorativeObject.getRenderable2();
			uploadZoneRenderable(
				ctx,
				zone,
				t,
				renderable2,
				uuid,
				preOrientation,
				0,
				decorativeObject.getX(),
				decorativeObject.getZ(),
				decorativeObject.getY(),
				-1,
				-1,
				-1,
				-1,
				decorativeObject.getId(),
				tileExX, tileExY, tileZ,
				vertexBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);
		}

		GroundObject groundObject = t.getGroundObject();
		if (groundObject != null && renderCallbackManager.drawObject(ctx.scene, groundObject)) {
			Renderable renderable = groundObject.getRenderable();
			uploadZoneRenderable(
				ctx,
				zone,
				t,
				renderable,
				ModelHash.packUuid(ModelHash.TYPE_GROUND_OBJECT, groundObject.getId()),
				HDUtils.getModelPreOrientation(groundObject.getConfig()),
				0,
				groundObject.getX(), groundObject.getZ(), groundObject.getY(),
				-1,
				-1, -1,
				-1,
				groundObject.getId(),
				tileExX, tileExY, tileZ,
				vertexBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);
		}

		GameObject[] gameObjects = t.getGameObjects();
		for (int i = 0; i < gameObjects.length; i++) {
			final GameObject gameObject = gameObjects[i];
			if (gameObject == null || !renderCallbackManager.drawObject(ctx.scene, gameObject))
				continue;

			if (ModelHash.isTemporaryObject(gameObject.getHash()))
				continue;

			Point min = gameObject.getSceneMinLocation();
			if (!min.equals(t.getSceneLocation()))
				continue;

			Point max = gameObject.getSceneMaxLocation();
			Renderable renderable = gameObject.getRenderable();
			uploadZoneRenderable(
				ctx,
				zone,
				t,
				renderable,
				ModelHash.packUuid(ModelHash.TYPE_GAME_OBJECT, gameObject.getId()),
				HDUtils.getModelPreOrientation(gameObject.getConfig()),
				gameObject.getModelOrientation(),
				gameObject.getX(), gameObject.getZ(), gameObject.getY(),
				min.getX(),
				min.getY(), max.getX(),
				max.getY(),
				gameObject.getId(),
				tileExX, tileExY, tileZ,
				vertexBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);
		}
	}

	private void estimateRenderableSize(Zone z, Renderable r, ModelOverride modelOverride) {
		boolean mightHaveTransparency = modelOverride.mightHaveTransparency;
		boolean mightBeDoubleSided = modelOverride.mightBeDoubleSided;
		Model m = null;
		if (r instanceof Model) {
			m = (Model) r;
		} else if (r instanceof DynamicObject) {
			var dynamic = (DynamicObject) r;
			m = dynamic.getModelZbuf();
			if (dynamic.getRecordedObjectComposition() != null) {
				mightHaveTransparency = true;
				mightBeDoubleSided = true;
			}
		}
		if (m == null)
			return;

		int faceCount = m.getFaceCount();
		byte[] transparencies = m.getFaceTransparencies();
		boolean isVanillaTextured = m.getFaceTextures() != null;
		byte modelTransparency = m.getTransparency();

		z.sizeF += faceCount;

		mightBeDoubleSided |= isVanillaTextured;
		if (mightBeDoubleSided)
			faceCount *= 2; // sizeF remains the same, since the double-sided faces will reuse the textureFaceIdx

		z.sizeO += faceCount;

		mightHaveTransparency |= transparencies != null || isVanillaTextured || modelTransparency != 0;
		if (mightHaveTransparency)
			z.sizeA += faceCount;

		z.sizeM++;
	}

	private void uploadZoneRenderable(
		ZoneSceneContext ctx,
		Zone zone,
		Tile tile,
		Renderable r,
		int uuid,
		int preOrientation,
		int orient,
		int x,
		int y,
		int z,
		int lx,
		int lz,
		int ux,
		int uz,
		int id,
		int tileExX, int tileExY, int tileZ,
		GpuIntBuffer opaqueBuffer,
		GpuIntBuffer alphaBuffer,
		GpuIntBuffer textureBuffer,
		GpuIntBuffer modelBuffer
	) {
		Model model;
		if (r instanceof Model) {
			model = (Model) r;
		} else if (r instanceof DynamicObject) {
			var dynamic = (DynamicObject) r;
			model = dynamic.getModelZbuf();

			if (model == null) {
				// The model will likely be drawn through drawDynamic, and may have an impostor
				zone.animatedDynamicObjectIds.add(id);
				return;
			}

			var composition = dynamic.getRecordedObjectComposition();
			if (composition != null)
				uuid = ModelHash.packUuid(ModelHash.TYPE_GAME_OBJECT, composition.getId());
		} else {
			return;
		}

		ModelOverride modelOverride = modelOverrideManager.getOverride(uuid, worldPos);
		if (modelOverride.hide)
			return;

		int alphaStart = alphaBuffer != null ? alphaBuffer.position() : 0;
		try {
			uploadStaticModel(
				ctx, zone, tile, model, modelOverride, uuid,
				preOrientation, orient,
				x - basex, y, z - basez,
				tileExX, tileExY, tileZ,
				opaqueBuffer,
				alphaBuffer,
				textureBuffer,
				modelBuffer
			);
		} catch (Throwable ex) {
			try (var gamevals = gamevalManager.obtainHandle()) {
				log.warn(
					"Error uploading {} {} {} {} (ID {}), override=\"{}\", opaque={}, alpha={}",
					r instanceof DynamicObject ? "dynamic" : "static",
					ModelHash.getTypeName(ModelHash.getUuidType(uuid)),
					ModelHash.getUuidSubType(uuid),
					gamevals.getObjectName(id),
					id,
					modelOverride.description,
					opaqueBuffer,
					alphaBuffer,
					ex
				);
			}
		}

		int alphaEnd = alphaBuffer != null ? alphaBuffer.position() : 0;
		if (alphaEnd > alphaStart) {
			if (lx > -1) {
				lx -= basex >> 7;
				lz -= basez >> 7;
				ux -= basex >> 7;
				uz -= basez >> 7;
				assert lx >= 0 : lx;
				assert lz >= 0 : lz;
				assert ux < 25 : ux; // largest object?
				assert uz < 25 : uz;
			}
			try {
				zone.addAlphaModel(
					plugin,
					materialManager,
					zone.glVaoA,
					zone.tboF,
					zone.tboFIA,
					zone.tboM,
					model, modelOverride, alphaStart, alphaEnd,
					x - basex, y + modelOverride.heightOffset, z - basez,
					lx, lz, ux, uz,
					rid, renderablePlane, id
				);
			} catch (Throwable ex) {
				try (var gamevals = gamevalManager.obtainHandle()) {
					log.warn(
						"Error adding alpha model for {} {} {} {} (ID {}), override=\"{}\", opaque={}, alpha={}",
						r instanceof DynamicObject ? "dynamic" : "static",
						ModelHash.getTypeName(ModelHash.getUuidType(uuid)),
						ModelHash.getUuidSubType(uuid),
						gamevals.getObjectName(id),
						id,
						modelOverride.description,
						opaqueBuffer,
						alphaBuffer,
						ex
					);
				}
			}
		}
	}

	@SuppressWarnings({ "UnnecessaryLocalVariable" })
	private void uploadTilePaint(
		ZoneSceneContext ctx,
		Zone zone,
		Tile tile,
		@Nullable SceneTilePaint paint,
		TileOverride override,
		boolean onlyWaterSurface,
		int tileExX, int tileExY, int tileZ,
		GpuIntBuffer opaqueBuffer,
		GpuIntBuffer textureBuffer,
		int lx,
		int lz
	) {
		int swColor = 0, seColor = 0, neColor = 0, nwColor = 0;
		int textureId = -1;
		if (paint != null) {
			swColor = paint.getSwColor();
			seColor = paint.getSeColor();
			neColor = paint.getNeColor();
			nwColor = paint.getNwColor();
			textureId = paint.getTexture();
		}

		if ((paint == null || neColor == HIDDEN_HSL) && !override.forced)
			return;

		WaterType waterType = proceduralGenerator.seasonalWaterType(override, textureId);
		if (onlyWaterSurface && waterType == WaterType.NONE)
			return;

		ctx.filledTiles[tileExX][tileExY] |= (byte) (1 << tileZ);

		if (!onlyWaterSurface && waterType.skipUnderwaterTerrain)
			return;

		if (writeCache == null)
			writeCache = new VertexWriteCache.Collection();
		writeCache.setOutputBuffers(opaqueBuffer, opaqueBuffer, textureBuffer, zoneTboFI, zoneTboFI);

		final boolean isTileVisBelow = (settings[tileZ][tileExX][tileExY] & TILE_FLAG_VIS_BELOW) != 0;
		int swHeight = tileHeights[tileZ][tileExX][tileExY];
		int seHeight = tileHeights[tileZ][tileExX + 1][tileExY];
		int neHeight = tileHeights[tileZ][tileExX + 1][tileExY + 1];
		int nwHeight = tileHeights[tileZ][tileExX][tileExY + 1];

		// 0,0
		final int lx0 = lx;
		final int lz0 = lz;

		// 1,0
		final int lx1 = lx + LOCAL_TILE_SIZE;
		final int lz1 = lz;

		// 1,1
		final int lx2 = lx + LOCAL_TILE_SIZE;
		final int lz2 = lz + LOCAL_TILE_SIZE;

		// 0,1
		final int lx3 = lx;
		final int lz3 = lz + LOCAL_TILE_SIZE;

		ProceduralGenerator.tileVertexKeys(ctx, tile, vertices, vertexKeys);
		int swVertexKey = vertexKeys[0];
		int seVertexKey = vertexKeys[1];
		int nwVertexKey = vertexKeys[2];
		int neVertexKey = vertexKeys[3];
		boolean neVertexIsOverlay = false;
		boolean nwVertexIsOverlay = false;
		boolean seVertexIsOverlay = false;
		boolean swVertexIsOverlay = false;

		int uvOrientation = 0;
		float uvScale = 1;

		Material swMaterial = Material.NONE;
		Material seMaterial = Material.NONE;
		Material neMaterial = Material.NONE;
		Material nwMaterial = Material.NONE;

		short[] swNormals = UP_NORMAL;
		short[] seNormals = UP_NORMAL;
		short[] neNormals = UP_NORMAL;
		short[] nwNormals = UP_NORMAL;

		int swTerrainData, seTerrainData, nwTerrainData, neTerrainData;
		swTerrainData = seTerrainData = nwTerrainData = neTerrainData = HDUtils.packTerrainData(true, 0, waterType, tileZ);

		if (!onlyWaterSurface) {
			swNormals = ctx.getVertexNormalOrDefault(swVertexKey, tileNormals[0], UP_NORMAL);
			seNormals = ctx.getVertexNormalOrDefault(seVertexKey, tileNormals[1], UP_NORMAL);
			neNormals = ctx.getVertexNormalOrDefault(neVertexKey, tileNormals[2], UP_NORMAL);
			nwNormals = ctx.getVertexNormalOrDefault(nwVertexKey, tileNormals[3], UP_NORMAL);
		}

		if (waterType == WaterType.NONE) {
			if (textureId != -1) {
				var material = materialManager.fromVanillaTexture(textureId);
				// Disable tile overrides for newly introduced vanilla textures
				if (material.isFallbackVanillaMaterial)
					override = NONE;
				swMaterial = seMaterial = neMaterial = nwMaterial = material;
			}

			boolean allowBlending =
				plugin.configGroundBlending &&
				textureId == -1 &&
				!proceduralGenerator.useDefaultColor(tile, override);
			boolean blendColors = plugin.configGroundBlendingColors && allowBlending;
			boolean blendTextures = plugin.configGroundBlendingTextures && allowBlending;

			GroundMaterial groundMaterial = null;
			if (override != TileOverride.NONE) {
				groundMaterial = override.groundMaterial;
				uvOrientation = override.uvOrientation;
				uvScale = override.uvScale;
				if (!blendColors) {
					swColor = override.modifyColor(swColor);
					seColor = override.modifyColor(seColor);
					nwColor = override.modifyColor(nwColor);
					neColor = override.modifyColor(neColor);
				}
			} else if (textureId == -1) {
				// Fall back to the default ground material if the tile is untextured
				groundMaterial = override.groundMaterial;
			}

			if (blendColors) {
				swColor = ctx.vertexTerrainColor.getOrDefault(swVertexKey, swColor);
				seColor = ctx.vertexTerrainColor.getOrDefault(seVertexKey, seColor);
				neColor = ctx.vertexTerrainColor.getOrDefault(neVertexKey, neColor);
				nwColor = ctx.vertexTerrainColor.getOrDefault(nwVertexKey, nwColor);
			}

			if (plugin.configGroundTextures) {
				if (blendTextures) {
					swMaterial = ctx.vertexTerrainTexture.getOrDefault(swVertexKey, swMaterial);
					seMaterial = ctx.vertexTerrainTexture.getOrDefault(seVertexKey, seMaterial);
					neMaterial = ctx.vertexTerrainTexture.getOrDefault(neVertexKey, neMaterial);
					nwMaterial = ctx.vertexTerrainTexture.getOrDefault(nwVertexKey, nwMaterial);
				} else if (groundMaterial != null) {
					swMaterial = groundMaterial.getRandomMaterial(worldPos[0], worldPos[1], worldPos[2]);
					seMaterial = groundMaterial.getRandomMaterial(worldPos[0] + 1, worldPos[1], worldPos[2]);
					nwMaterial = groundMaterial.getRandomMaterial(worldPos[0], worldPos[1] + 1, worldPos[2]);
					neMaterial = groundMaterial.getRandomMaterial(worldPos[0] + 1, worldPos[1] + 1, worldPos[2]);
				}
			}

			if (ctx.isVertexOverlay(neVertexKey) && ctx.isVertexUnderlay(neVertexKey))
				neVertexIsOverlay = true;
			if (ctx.isVertexOverlay(nwVertexKey) && ctx.isVertexUnderlay(nwVertexKey))
				nwVertexIsOverlay = true;
			if (ctx.isVertexOverlay(seVertexKey) && ctx.isVertexUnderlay(seVertexKey))
				seVertexIsOverlay = true;
			if (ctx.isVertexOverlay(swVertexKey) && ctx.isVertexUnderlay(swVertexKey))
				swVertexIsOverlay = true;
		} else if (onlyWaterSurface) {
			// set colors for the shoreline to create a foam effect in the water shader
			swColor = seColor = nwColor = neColor = 127;

			if (ctx.isVertexWater(swVertexKey) && ctx.isVertexLand(swVertexKey))
				swColor = 0;
			if (ctx.isVertexWater(seVertexKey) && ctx.isVertexLand(seVertexKey))
				seColor = 0;
			if (ctx.isVertexWater(nwVertexKey) && ctx.isVertexLand(nwVertexKey))
				nwColor = 0;
			if (ctx.isVertexWater(neVertexKey) && ctx.isVertexLand(neVertexKey))
				neColor = 0;

			if (seColor == 0 && nwColor == 0 && (neColor == 0 || swColor == 0))
				swColor = seColor = nwColor = neColor = 1 << 16; // Bias depth a bit if it's flush with underwater geometry
		} else {
			// Underwater geometry
			swColor = seColor = neColor = nwColor = UNDERWATER_HSL;

			if (plugin.configGroundTextures) {
				GroundMaterial groundMaterial = GroundMaterial.UNDERWATER_GENERIC;
				swMaterial = groundMaterial.getRandomMaterial(worldPos[0], worldPos[1], worldPos[2]);
				seMaterial = groundMaterial.getRandomMaterial(worldPos[0] + 1, worldPos[1], worldPos[2]);
				nwMaterial = groundMaterial.getRandomMaterial(worldPos[0], worldPos[1] + 1, worldPos[2]);
				neMaterial = groundMaterial.getRandomMaterial(worldPos[0] + 1, worldPos[1] + 1, worldPos[2]);
			}

			int swDepth = ctx.getVertexUnderwaterDepth(swVertexKey);
			int seDepth = ctx.getVertexUnderwaterDepth(seVertexKey);
			int nwDepth = ctx.getVertexUnderwaterDepth(nwVertexKey);
			int neDepth = ctx.getVertexUnderwaterDepth(neVertexKey);
			swHeight += swDepth;
			seHeight += seDepth;
			nwHeight += nwDepth;
			neHeight += neDepth;

			swTerrainData = HDUtils.packTerrainData(true, max(1, swDepth), waterType, tileZ);
			seTerrainData = HDUtils.packTerrainData(true, max(1, seDepth), waterType, tileZ);
			nwTerrainData = HDUtils.packTerrainData(true, max(1, nwDepth), waterType, tileZ);
			neTerrainData = HDUtils.packTerrainData(true, max(1, neDepth), waterType, tileZ);
		}

		swHeight -= override.heightOffset;
		seHeight -= override.heightOffset;
		neHeight -= override.heightOffset;
		nwHeight -= override.heightOffset;

		zone.minY = min(zone.minY, min(min(swHeight, seHeight), min(neHeight, nwHeight)));
		zone.maxY = max(zone.maxY, max(max(swHeight, seHeight), max(neHeight, nwHeight)));

		int swMaterialData = swMaterial.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, swVertexIsOverlay);
		int seMaterialData = seMaterial.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, seVertexIsOverlay);
		int nwMaterialData = nwMaterial.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, nwVertexIsOverlay);
		int neMaterialData = neMaterial.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, neVertexIsOverlay);

		float uvcos = -uvScale, uvsin = 0;
		if (uvOrientation % 2048 != 0) {
			float rad = -uvOrientation * JAU_TO_RAD;
			uvcos = cos(rad) * -uvScale;
			uvsin = sin(rad) * -uvScale;
		}
		float uvx = worldPos[0];
		float uvy = worldPos[1];
		float tmp = uvx;
		uvx = fract(uvx * uvcos - uvy * uvsin);
		uvy = fract(tmp * uvsin + uvy * uvcos);

		final var vb = writeCache.getVertexBuffer();
		final var tb = writeCache.getTextureBuffer();

		int texturedFaceIdx = tb.putStaticFace(
			neColor, nwColor, seColor,
			neMaterialData, nwMaterialData, seMaterialData,
			neTerrainData, nwTerrainData, seTerrainData
		);

		vb.putVertex(
			lx2, neHeight, lz2,
			uvx, uvy,
			packOct16(neNormals[0], neNormals[1], neNormals[2]),
			texturedFaceIdx, false
		);

		vb.putVertex(
			lx3, nwHeight, lz3,
			uvx - uvcos, uvy - uvsin,
			packOct16(nwNormals[0], nwNormals[1], nwNormals[2]),
			texturedFaceIdx, false
		);

		vb.putVertex(
			lx1, seHeight, lz1,
			uvx + uvsin, uvy - uvcos,
			packOct16(seNormals[0], seNormals[1], seNormals[2]),
			texturedFaceIdx, false
		);

		boolean isDoubleSided = !onlyWaterSurface && (!isTileVisBelow && tileZ != 0 || override.doubleSidedFaces);
		if (isDoubleSided) {
			vb.putVertex(
				lx1, seHeight, lz1,
				uvx + uvsin, uvy - uvcos,
				packOct16(-seNormals[0], -seNormals[1], -seNormals[2]),
				texturedFaceIdx, true
			);

			vb.putVertex(
				lx3, nwHeight, lz3,
				uvx - uvcos, uvy - uvsin,
				packOct16(-nwNormals[0], -nwNormals[1], -nwNormals[2]),
				texturedFaceIdx, true
			);

			vb.putVertex(
				lx2, neHeight, lz2,
				uvx, uvy,
				packOct16(-neNormals[0], -neNormals[1], -neNormals[2]),
				texturedFaceIdx, true
			);
		}

		texturedFaceIdx = tb.findStaticFace(
			swColor, seColor, nwColor,
			swMaterialData, seMaterialData, nwMaterialData,
			swTerrainData, seTerrainData, nwTerrainData
		);
		if (texturedFaceIdx == -1) {
			texturedFaceIdx = tb.putStaticFace(
				swColor, seColor, nwColor,
				swMaterialData, seMaterialData, nwMaterialData,
				swTerrainData, seTerrainData, nwTerrainData
			);
		}

		vb.putVertex(
			lx0, swHeight, lz0,
			uvx - uvcos + uvsin, uvy - uvsin - uvcos,
			packOct16(swNormals[0], swNormals[1], swNormals[2]),
			texturedFaceIdx, false
		);

		vb.putVertex(
			lx1, seHeight, lz1,
			uvx + uvsin, uvy - uvcos,
			packOct16(seNormals[0], seNormals[1], seNormals[2]),
			texturedFaceIdx, false
		);

		vb.putVertex(
			lx3, nwHeight, lz3,
			uvx - uvcos, uvy - uvsin,
			packOct16(nwNormals[0], nwNormals[1], nwNormals[2]),
			texturedFaceIdx, false
		);

		if (isDoubleSided) {
			vb.putVertex(
				lx3, nwHeight, lz3,
				uvx - uvcos, uvy - uvsin,
				packOct16(-nwNormals[0], -nwNormals[1], -nwNormals[2]),
				texturedFaceIdx, true
			);

			vb.putVertex(
				lx1, seHeight, lz1,
				uvx + uvsin, uvy - uvcos,
				packOct16(-seNormals[0], -seNormals[1], -seNormals[2]),
				texturedFaceIdx, true
			);

			vb.putVertex(
				lx0, swHeight, lz0,
				uvx - uvcos + uvsin, uvy - uvsin - uvcos,
				packOct16(-swNormals[0], -swNormals[1], -swNormals[2]),
				texturedFaceIdx, true
			);
		}

		writeCache.release();
	}

	private void uploadTileModel(
		ZoneSceneContext ctx,
		Zone zone,
		Tile tile,
		SceneTileModel model,
		boolean onlyWaterSurface,
		int tileExX, int tileExY, int tileZ,
		int basex, int basez,
		GpuIntBuffer opaqueBuffer,
		GpuIntBuffer textureBuffer
	) {
		if (writeCache == null)
			writeCache = new VertexWriteCache.Collection();
		writeCache.setOutputBuffers(opaqueBuffer, opaqueBuffer, textureBuffer, zoneTboFI, zoneTboFI);

		final int[] triangleTextures = model.getTriangleTextureId();
		boolean isFallbackWater = false;
		if (triangleTextures != null) {
			for (int textureId : triangleTextures) {
				if (textureId != -1 && proceduralGenerator.seasonalWaterType(TileOverride.NONE, textureId) != WaterType.NONE) {
					isFallbackWater = true;
					break;
				}
			}
		}
		var overlayOverride = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_OVERLAY);
		var underlayOverride = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_UNDERLAY);
		WaterType overlayWaterType = proceduralGenerator.seasonalWaterType(overlayOverride, 0);
		WaterType underlayWaterType = proceduralGenerator.seasonalWaterType(underlayOverride, 0);
		boolean isOverlayWater = overlayWaterType != WaterType.NONE;
		boolean isUnderlayWater = underlayWaterType != WaterType.NONE;
		if (onlyWaterSurface && !isFallbackWater && !isOverlayWater && !isUnderlayWater)
			return;

		ctx.filledTiles[tileExX][tileExY] |= (byte) (1 << tileZ);

		final boolean isTileVisBelow = (settings[tileZ][tileExX][tileExY] & TILE_FLAG_VIS_BELOW) != 0;
		final int[] faceX = model.getFaceX();
		final int[] faceY = model.getFaceY();
		final int[] faceZ = model.getFaceZ();

		final int[] vertexX = model.getVertexX();
		final int[] vertexY = model.getVertexY();
		final int[] vertexZ = model.getVertexZ();

		final int[] triangleColorA = model.getTriangleColorA();
		final int[] triangleColorB = model.getTriangleColorB();
		final int[] triangleColorC = model.getTriangleColorC();

		final int faceCount = faceX.length;

		var sceneLoc = tile.getSceneLocation();
		int tileX = sceneLoc.getX();
		int tileY = sceneLoc.getY();

		for (int face = 0; face < faceCount; ++face) {
			int colorA = triangleColorA[face];
			int colorB = triangleColorB[face];
			int colorC = triangleColorC[face];
			boolean isOverlay = ProceduralGenerator.isOverlayFace(tile, face);
			var override = isOverlay ? overlayOverride : underlayOverride;
			if (colorA == HIDDEN_HSL && !override.forced)
				continue;

			int textureId = triangleTextures == null ? -1 : triangleTextures[face];
			WaterType waterType = proceduralGenerator.seasonalWaterType(override, textureId);
			boolean isWater = waterType != WaterType.NONE;
			if (onlyWaterSurface && !isWater)
				continue;
			if (!onlyWaterSurface && waterType.skipUnderwaterTerrain)
				continue;

			final int vertex0 = faceX[face];
			final int vertex1 = faceY[face];
			final int vertex2 = faceZ[face];

			// vertexes are stored in scene local, convert to tile local
			int lx0 = vertexX[vertex0] - basex;
			int ly0 = vertexY[vertex0];
			int lz0 = vertexZ[vertex0] - basez;

			int lx1 = vertexX[vertex1] - basex;
			int ly1 = vertexY[vertex1];
			int lz1 = vertexZ[vertex1] - basez;

			int lx2 = vertexX[vertex2] - basex;
			int ly2 = vertexY[vertex2];
			int lz2 = vertexZ[vertex2] - basez;

			ProceduralGenerator.faceVertexKeys(tile, face, vertices, vertexKeys);
			ProceduralGenerator.faceLocalVertices(tile, face, vertices);

			int vertexKeyA = vertexKeys[0];
			int vertexKeyB = vertexKeys[1];
			int vertexKeyC = vertexKeys[2];

			boolean vertexAIsOverlay = false;
			boolean vertexBIsOverlay = false;
			boolean vertexCIsOverlay = false;

			Material materialA = Material.NONE;
			Material materialB = Material.NONE;
			Material materialC = Material.NONE;

			int uvOrientation = 0;
			float uvScale = 1;

			short[] normalsA = UP_NORMAL;
			short[] normalsB = UP_NORMAL;
			short[] normalsC = UP_NORMAL;

			int terrainDataA, terrainDataB, terrainDataC;
			terrainDataA = terrainDataB = terrainDataC = HDUtils.packTerrainData(true, 0, waterType, tileZ);

			if (!onlyWaterSurface) {
				normalsA = ctx.getVertexNormalOrDefault(vertexKeyA, tileNormals[0], UP_NORMAL);
				normalsB = ctx.getVertexNormalOrDefault(vertexKeyB, tileNormals[1], UP_NORMAL);
				normalsC = ctx.getVertexNormalOrDefault(vertexKeyC, tileNormals[2], UP_NORMAL);
			}

			if (!isWater) {
				if (textureId != -1) {
					var material = materialManager.fromVanillaTexture(textureId);
					// Disable tile overrides for newly introduced vanilla textures
					if (material.isFallbackVanillaMaterial)
						override = NONE;
					materialA = materialB = materialC = material;
				}

				GroundMaterial groundMaterial = null;

				boolean allowBlending =
					plugin.configGroundBlending &&
					textureId == -1 &&
					!(isOverlay && proceduralGenerator.useDefaultColor(tile, override));
				boolean blendColors = plugin.configGroundBlendingColors && allowBlending;
				boolean blendTextures = plugin.configGroundBlendingTextures && allowBlending;

				if (override != TileOverride.NONE) {
					groundMaterial = override.groundMaterial;
					uvOrientation = override.uvOrientation;
					uvScale = override.uvScale;
					if (!blendColors) {
						colorA = override.modifyColor(colorA);
						colorB = override.modifyColor(colorB);
						colorC = override.modifyColor(colorC);
					}
				} else if (textureId == -1) {
					// Fall back to the default ground material if the tile is untextured
					groundMaterial = override.groundMaterial;
				}

				if (blendColors) {
					colorA = ctx.vertexTerrainColor.getOrDefault(vertexKeyA, colorA);
					colorB = ctx.vertexTerrainColor.getOrDefault(vertexKeyB, colorB);
					colorC = ctx.vertexTerrainColor.getOrDefault(vertexKeyC, colorC);
				}

				if (plugin.configGroundTextures) {
					if (blendTextures) {
						materialA = ctx.vertexTerrainTexture.getOrDefault(vertexKeyA, materialA);
						materialB = ctx.vertexTerrainTexture.getOrDefault(vertexKeyB, materialB);
						materialC = ctx.vertexTerrainTexture.getOrDefault(vertexKeyC, materialC);
					} else if (groundMaterial != null) {
						materialA = groundMaterial.getRandomMaterial(
							worldPos[0] + (vertices[0][0] >> LOCAL_COORD_BITS),
							worldPos[1] + (vertices[0][1] >> LOCAL_COORD_BITS),
							worldPos[2]
						);
						materialB = groundMaterial.getRandomMaterial(
							worldPos[0] + (vertices[1][0] >> LOCAL_COORD_BITS),
							worldPos[1] + (vertices[1][1] >> LOCAL_COORD_BITS),
							worldPos[2]
						);
						materialC = groundMaterial.getRandomMaterial(
							worldPos[0] + (vertices[2][0] >> LOCAL_COORD_BITS),
							worldPos[1] + (vertices[2][1] >> LOCAL_COORD_BITS),
							worldPos[2]
						);
					}
				}
			} else if (onlyWaterSurface) {
				// set colors for the shoreline to create a foam effect in the water shader
				colorA = colorB = colorC = 127;
				if (ctx.isVertexWater(vertexKeyA) && ctx.isVertexLand(vertexKeyA))
					colorA = 0;
				if (ctx.isVertexWater(vertexKeyB) && ctx.isVertexLand(vertexKeyB))
					colorB = 0;
				if (ctx.isVertexWater(vertexKeyC) && ctx.isVertexLand(vertexKeyC))
					colorC = 0;
				if (colorA == 0 && colorB == 0 && colorC == 0)
					colorA = colorB = colorC = 1 << 16; // Bias depth a bit if it's flush with underwater geometry
			} else {
				// Underwater geometry
				colorA = colorB = colorC = UNDERWATER_HSL;

				if (plugin.configGroundTextures) {
					GroundMaterial groundMaterial = GroundMaterial.UNDERWATER_GENERIC;
					materialA = groundMaterial.getRandomMaterial(
						worldPos[0] + (vertices[0][0] >> LOCAL_COORD_BITS),
						worldPos[1] + (vertices[0][2] >> LOCAL_COORD_BITS),
						worldPos[2]
					);
					materialB = groundMaterial.getRandomMaterial(
						worldPos[0] + (vertices[1][0] >> LOCAL_COORD_BITS),
						worldPos[1] + (vertices[1][2] >> LOCAL_COORD_BITS),
						worldPos[2]
					);
					materialC = groundMaterial.getRandomMaterial(
						worldPos[0] + (vertices[2][0] >> LOCAL_COORD_BITS),
						worldPos[1] + (vertices[2][2] >> LOCAL_COORD_BITS),
						worldPos[2]
					);
				}

				int depthA = ctx.getVertexUnderwaterDepth(vertexKeyA);
				int depthB = ctx.getVertexUnderwaterDepth(vertexKeyB);
				int depthC = ctx.getVertexUnderwaterDepth(vertexKeyC);
				ly0 += depthA;
				ly1 += depthB;
				ly2 += depthC;

				terrainDataA = HDUtils.packTerrainData(true, max(1, depthA), waterType, tileZ);
				terrainDataB = HDUtils.packTerrainData(true, max(1, depthB), waterType, tileZ);
				terrainDataC = HDUtils.packTerrainData(true, max(1, depthC), waterType, tileZ);
			}

			if (ctx.isVertexOverlay(vertexKeyA) && ctx.isVertexUnderlay(vertexKeyA))
				vertexAIsOverlay = true;
			if (ctx.isVertexOverlay(vertexKeyB) && ctx.isVertexUnderlay(vertexKeyB))
				vertexBIsOverlay = true;
			if (ctx.isVertexOverlay(vertexKeyC) && ctx.isVertexUnderlay(vertexKeyC))
				vertexCIsOverlay = true;

			ly0 -= override.heightOffset;
			ly1 -= override.heightOffset;
			ly2 -= override.heightOffset;

			zone.minY = min(zone.minY, min(ly0, min(ly1, ly2)));
			zone.maxY = max(zone.maxY, max(ly0, max(ly1, ly2)));

			int materialDataA = materialA.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, vertexAIsOverlay);
			int materialDataB = materialB.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, vertexBIsOverlay);
			int materialDataC = materialC.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, vertexCIsOverlay);

			float uvcos = -uvScale, uvsin = 0;
			if (uvOrientation % 2048 != 0) {
				float rad = -uvOrientation * JAU_TO_RAD;
				uvcos = cos(rad) * -uvScale;
				uvsin = sin(rad) * -uvScale;
			}

			float uvx = fract(worldPos[0] * uvcos - worldPos[1] * uvsin);
			float uvy = fract(worldPos[0] * uvsin + worldPos[1] * uvcos);

			float dx, dz;
			dx = (float) lx0 / LOCAL_TILE_SIZE - tileX;
			dz = (float) lz0 / LOCAL_TILE_SIZE - tileY;
			float uvAx = uvx + dx * uvcos - dz * uvsin;
			float uvAy = uvy + dx * uvsin + dz * uvcos;
			dx = (float) lx1 / LOCAL_TILE_SIZE - tileX;
			dz = (float) lz1 / LOCAL_TILE_SIZE - tileY;
			float uvBx = uvx + dx * uvcos - dz * uvsin;
			float uvBy = uvy + dx * uvsin + dz * uvcos;
			dx = (float) lx2 / LOCAL_TILE_SIZE - tileX;
			dz = (float) lz2 / LOCAL_TILE_SIZE - tileY;
			float uvCx = uvx + dx * uvcos - dz * uvsin;
			float uvCy = uvy + dx * uvsin + dz * uvcos;

			final VertexWriteCache vb = writeCache.getVertexBuffer();
			final VertexWriteCache tb = writeCache.getTextureBuffer();

			int texturedFaceIdx = tb.findStaticFace(
				colorA, colorB, colorC,
				materialDataA, materialDataB, materialDataC,
				terrainDataA, terrainDataB, terrainDataC
			);

			if (texturedFaceIdx == -1) {
				texturedFaceIdx = tb.putStaticFace(
					colorA, colorB, colorC,
					materialDataA, materialDataB, materialDataC,
					terrainDataA, terrainDataB, terrainDataC
				);
			}

			vb.putVertex(
				lx0, ly0, lz0,
				uvAx, uvAy,
				packOct16(normalsA[0], normalsA[1], normalsA[2]),
				texturedFaceIdx, false
			);

			vb.putVertex(
				lx1, ly1, lz1,
				uvBx, uvBy,
				packOct16(normalsB[0], normalsB[1], normalsB[2]),
				texturedFaceIdx, false
			);

			vb.putVertex(
				lx2, ly2, lz2,
				uvCx, uvCy,
				packOct16(normalsC[0], normalsC[1], normalsC[2]),
				texturedFaceIdx, false
			);

			boolean isDoubleSided = !onlyWaterSurface && (!isTileVisBelow && tileZ != 0 || override.doubleSidedFaces);
			if (isDoubleSided) {
				vb.putVertex(
					lx2, ly2, lz2,
					uvCx, uvCy,
					packOct16(-normalsC[0], -normalsC[1], -normalsC[2]),
					texturedFaceIdx, true
				);

				vb.putVertex(
					lx1, ly1, lz1,
					uvBx, uvBy,
					packOct16(-normalsB[0], -normalsB[1], -normalsB[2]),
					texturedFaceIdx, true
				);

				vb.putVertex(
					lx0, ly0, lz0,
					uvAx, uvAy,
					packOct16(-normalsA[0], -normalsA[1], -normalsA[2]),
					texturedFaceIdx, true
				);
			}
		}
		writeCache.release();
	}

	private static void writeModelData(
		IntBuffer modelBuffer,
		float x,
		float y,
		float z,
		float fade,
		Model model,
		ModelOverride override,
		WorldViewContext viewCtx,
		@Nullable Zone zone
	) {
		// Pre-scene models such as the vanilla skybox do not belong to a zone
		final float zoneFade = zone == null ? 0 : zone.fadingAlpha;
		// MODEL_DATA_FORMAT
		modelBuffer
			.put(viewCtx != null && viewCtx.uboWorldViewStruct != null ? viewCtx.uboWorldViewStruct.worldViewIdx + 1 : 0)
			.put(viewCtx != null ? 0 : MODEL_DATA_IS_STATIC)
			.put(Float.floatToIntBits(x))
			.put(Float.floatToIntBits(y))
			.put(Float.floatToIntBits(z))
			.put(model.getModelHeight())
			.put(Float.floatToIntBits(viewCtx != null ? saturate(max(zoneFade, fade)) : -1.0f));
	}

	public static int writeStaticModelData(IntBuffer modelBuffer, int x, int y, int z, Model model, ModelOverride override, Zone zone) {
		final int modelIdx = modelBuffer.position() / MODEL_DATA_NUM_INTS;

		writeModelData(modelBuffer, x, y, z, 0.0f, model, override, null, zone);

		assert modelBuffer.position() % MODEL_DATA_NUM_INTS == 0;
		return modelIdx + 1;
	}

	public static int writeDynamicModelData(
		GLMappedBufferIntWriter.ReservedView view,
		float x,
		float y,
		float z,
		float fade,
		Model model,
		ModelOverride override,
		WorldViewContext viewCtx,
		@Nullable Zone zone
	) {
		final int modelIdx = view.getOffsetInts() / MODEL_DATA_NUM_INTS;

		writeModelData(view.getBuffer(), x, y, z, fade, model, override, viewCtx, zone);

		assert view.getOffsetInts() % MODEL_DATA_NUM_INTS == 0;
		return modelIdx + 1;
	}

	// scene upload
	private int uploadStaticModel(
		ZoneSceneContext ctx,
		Zone zone,
		Tile tile,
		Model model,
		ModelOverride modelOverride,
		int uuid,
		int preOrientation, int orientation,
		int x, int y, int z,
		int tileExX, int tileExY, int tileZ,
		GpuIntBuffer opaqueBuffer,
		GpuIntBuffer alphaBuffer,
		GpuIntBuffer textureBuffer,
		GpuIntBuffer modelBuffer
	) {
		if (writeCache == null)
			writeCache = new VertexWriteCache.Collection();
		writeCache.setOutputBuffers(opaqueBuffer, alphaBuffer, textureBuffer, zoneTboFI, zoneTboFIA);

		final int faceCount = model.getFaceCount();
		final int vertexCount = model.getVerticesCount();

		final float[] vertexX = model.getVerticesX();
		final float[] vertexY = model.getVerticesY();
		final float[] vertexZ = model.getVerticesZ();

		final int[] indices1 = model.getFaceIndices1();
		final int[] indices2 = model.getFaceIndices2();
		final int[] indices3 = model.getFaceIndices3();

		final short[] unlitFaceColors = plugin.configUnlitFaceColors ? model.getUnlitFaceColors() : null;
		final int[] color1s = model.getFaceColors1();
		final int[] color2s = model.getFaceColors2();
		final int[] color3s = model.getFaceColors3();

		final int[] xVertexNormals = model.getVertexNormalsX();
		final int[] yVertexNormals = model.getVertexNormalsY();
		final int[] zVertexNormals = model.getVertexNormalsZ();
		final boolean modelHasNormals = xVertexNormals != null && yVertexNormals != null && zVertexNormals != null;

		final short[] faceTextures = model.getFaceTextures();
		final byte[] textureFaces = model.getTextureFaces();

		final byte[] bias = model.getFaceBias();
		final byte[] transparencies = model.getFaceTransparencies();
		final float modelHeight = model.getModelHeight();
		final byte modelTransparency = model.getTransparency();

		if (modelOverride.rotate != 0)
			orientation = (int) (modelOverride.rotate * DEG_TO_JAU);

		int orientSin = 0;
		int orientCos = 0;
		if (orientation != 0) {
			orientation = mod(orientation, 2048);
			orientSin = SINE[orientation];
			orientCos = COSINE[orientation];
		}

		ensureVerticesAllocated(vertexCount);

		y += modelOverride.heightOffset;

		for (int v = 0, vertexOffset = 0; v < vertexCount; ++v) {
			int vx = (int) vertexX[v];
			int vy = (int) vertexY[v];
			int vz = (int) vertexZ[v];
			float heightFrac = modelOverride.terrainVertexSnap ? abs(vy / modelHeight) : 0.0f;

			if (orientation != 0) {
				int x0 = vx;
				vx = vz * orientSin + x0 * orientCos >> 16;
				vz = vz * orientCos - x0 * orientSin >> 16;
			}

			vx += x;
			vy += y;
			vz += z;

			if (modelOverride.terrainVertexSnap && heightFrac <= modelOverride.terrainVertexSnapThreshold) {
				int vertexTileExX = clamp(ctx.sceneOffset + ((vx + basex) / 128), 0, EXTENDED_SCENE_SIZE - 1);
				int vertexTileExY = clamp(ctx.sceneOffset + ((vz + basez) / 128), 0, EXTENDED_SCENE_SIZE - 1);

				float h00 = tileHeights[tileZ][vertexTileExX][vertexTileExY];
				float h10 = tileHeights[tileZ][vertexTileExX + 1][vertexTileExY];
				float h01 = tileHeights[tileZ][vertexTileExX][vertexTileExY + 1];
				float h11 = tileHeights[tileZ][vertexTileExX + 1][vertexTileExY + 1];

				float hx0 = mix(h00, h10, (vx % 128.0f) / 128.0f);
				float hx1 = mix(h01, h11, (vx % 128.0f) / 128.0f);
				float h = mix(hx0, hx1, (vz % 128.0f) / 128.0f);

				float blend = divide(heightFrac, modelOverride.terrainVertexSnapThreshold);
				vy = (int) mix(h, vy, blend);
			}

			zone.minX = min(zone.minX, vx);
			zone.minY = min(zone.minY, vy);
			zone.minZ = min(zone.minZ, vz);
			zone.maxX = max(zone.maxX, vx);
			zone.maxY = max(zone.maxY, vy);
			zone.maxZ = max(zone.maxZ, vz);

			modelVertices[vertexOffset++] = (short) vx;
			modelVertices[vertexOffset++] = (short) vy;
			modelVertices[vertexOffset++] = (short) vz;
		}

		boolean isVanillaTextured = faceTextures != null;

		final Material baseMaterial = modelOverride.material;
		final ModelOverride[] faceOverrides = modelOverride.faceOverrides;
		final Material textureMaterial = modelOverride.textureMaterial;
		final boolean customUvs = modelOverride.hasCustomUvs(model);

		int modelX = x, modelZ = z;
		if (modelOverride.positionTileSnapping > 0) {
			float snapping = modelOverride.positionTileSnapping * LOCAL_HALF_TILE_SIZE;
			modelX = (int) (floor(modelX / snapping) * snapping);
			modelZ = (int) (floor(modelZ / snapping) * snapping);
		}

		final int modelIdx = writeStaticModelData(modelBuffer.getBuffer(), modelX, y, modelZ, model, modelOverride, zone);

		int len = 0;
		for (int face = 0; face < faceCount; ++face) {
			int color1 = color1s[face];
			int color2 = color2s[face];
			int color3 = color3s[face];

			if (color3 == -1) {
				color2 = color3 = color1;
			} else if (color3 == -2) {
				continue;
			}

			if (unlitFaceColors != null)
				color1 = color2 = color3 = unlitFaceColors[face] & 0xFFFF;

			int transparency = readFaceTransparency(modelTransparency, transparencies, face);
			if (transparency == 255)
				continue;

			UvType uvType = UvType.GEOMETRY;
			Material material = baseMaterial;
			ModelOverride faceOverride = modelOverride;
			if (faceOverrides != null && face < faceOverrides.length) {
				faceOverride = faceOverrides[face];
				material = faceOverride.material;
			}

			int textureId = isVanillaTextured ? faceTextures[face] : -1;
			boolean isTextured = textureId != -1;
			if (faceOverride == modelOverride) {
				if (isTextured) {
					uvType = UvType.VANILLA;
					if (textureMaterial != Material.NONE) {
						material = textureMaterial;
					} else {
						material = materialManager.fromVanillaTexture(textureId);
						if (modelOverride.materialOverrides != null) {
							var override = modelOverride.materialOverrides.get(material);
							if (override != null) {
								faceOverride = override;
								material = faceOverride.textureMaterial;
							}
						}
					}
				} else if (modelOverride.colorOverrides != null) {
					final int ahsl = (0xFF - transparency) << 16 | color1;
					final var override = modelOverride.testColorOverrides(ahsl);
					if (override != null) {
						faceOverride = override;
						material = faceOverride.material;
					}
				}
			}

			if (faceOverride.hide)
				continue;

			final int triangleA = indices1[face];
			final int triangleB = indices2[face];
			final int triangleC = indices3[face];

			int vertexOffset = triangleA * 3;
			final short vx1 = modelVertices[vertexOffset];
			final short vy1 = modelVertices[vertexOffset + 1];
			final short vz1 = modelVertices[vertexOffset + 2];

			vertexOffset = triangleB * 3;
			final short vx2 = modelVertices[vertexOffset];
			final short vy2 = modelVertices[vertexOffset + 1];
			final short vz2 = modelVertices[vertexOffset + 2];

			vertexOffset = triangleC * 3;
			final short vx3 = modelVertices[vertexOffset];
			final short vy3 = modelVertices[vertexOffset + 1];
			final short vz3 = modelVertices[vertexOffset + 2];

			boolean keepShading = isTextured;
			if (isTextured) {
				// Without overriding the color for textured faces, vanilla shading remains pretty noticeable even after
				// the approximate reversal above. Ardougne rooftops is a good example, where vanilla shading results in a
				// weird-looking tint. The brightness clamp afterward is required to reduce the over-exposure introduced.
				color1 = color2 = color3 = 90;
			} else {
				// Hide fake shadows or lighting that is often baked into models by making the fake shadow transparent
				if (plugin.configHideFakeShadows && faceOverride.hideVanillaShadows && HDUtils.isBakedGroundShading(model, face))
					continue;

				if (faceOverride.inheritTileColorType != InheritTileColorType.NONE) {
					SceneTileModel tileModel = tile.getSceneTileModel();
					SceneTilePaint tilePaint = tile.getSceneTilePaint();

					if (tilePaint != null || tileModel != null) {
						// No point in inheriting tilepaint color if the ground tile does not have a color, for example above a cave wall
						if (
							tilePaint != null &&
							tilePaint.getTexture() == -1 &&
							tilePaint.getRBG() != 0 &&
							tilePaint.getNeColor() != HIDDEN_HSL
						) {
							// Since tile colors are guaranteed to have the same hue and saturation per face,
							// we can blend without converting from HSL to RGB
							int averageColor =
								(tilePaint.getSwColor() + tilePaint.getNwColor() + tilePaint.getNeColor() + tilePaint.getSeColor()) / 4;

							averageColor = ctx.getTileOverride(tileZ, tileExX, tileExY, TILE_OVERRIDE_MAIN).modifyColor(averageColor);
							color1 = color2 = color3 = averageColor;

							// Let the shader know vanilla shading reversal should be skipped for this face
							keepShading = true;
						} else if (tileModel != null && tileModel.getTriangleTextureId() == null) {
							int faceColorIndex = -1;
							for (int i = 0; i < tileModel.getTriangleColorA().length; i++) {
								boolean isOverlay = ProceduralGenerator.isOverlayFace(tile, i);
								// Use underlay if the tile does not have an overlay, useful for rocks in cave corners.
								if (faceOverride.inheritTileColorType == InheritTileColorType.UNDERLAY
									|| tileModel.getModelOverlay() == 0) {
									// pulling the color from UNDERLAY is more desirable for green grass tiles
									// OVERLAY pulls in path color which is not desirable for grass next to paths
									if (!isOverlay) {
										faceColorIndex = i;
										break;
									}
								} else if (faceOverride.inheritTileColorType == InheritTileColorType.OVERLAY) {
									if (isOverlay) {
										// OVERLAY used in dirt/path/house tile color blend better with rubbles/rocks
										faceColorIndex = i;
										break;
									}
								}
							}

							if (faceColorIndex != -1) {
								int color = tileModel.getTriangleColorA()[faceColorIndex];
								if (color != HIDDEN_HSL) {
									var override = ctx.getTileOverride(
										tileZ, tileExX, tileExY,
										faceOverride.inheritTileColorType == InheritTileColorType.OVERLAY ?
											TILE_OVERRIDE_OVERLAY : TILE_OVERRIDE_UNDERLAY
									);

									color = override.modifyColor(color);
									color1 = color2 = color3 = color;

									// Let the shader know vanilla shading reversal should be skipped for this face
									keepShading = true;
								}
							}
						}
					}
				}

				if (plugin.configLegacyTzHaarReskin && faceOverride.tzHaarRecolorType != TzHaarRecolorType.NONE) {
					ProceduralGenerator.recolorTzHaar(
						faceOverride,
						model,
						face,
						color1,
						color2,
						color3,
						tzHaarRecolored
					);
					color1 = tzHaarRecolored[0];
					color2 = tzHaarRecolored[1];
					color3 = tzHaarRecolored[2];
				}
			}

			// Vanilla textures should always have a constant white background
			if (material.vanillaTextureIndex != -1) {
				color1 = color2 = color3 = 90;
				keepShading = true;
			}

			if (faceOverride.modifiesColor) {
				color1 = faceOverride.modifyColor(color1);
				color2 = faceOverride.modifyColor(color2);
				color3 = faceOverride.modifyColor(color3);
			}

			int textureFace = textureFaces != null ? textureFaces[face] : -1;
			if (material != Material.NONE) {
				uvType = faceOverride.uvType;
				if (textureId != -1 && faceOverride.retainVanillaUvs)
					uvType = UvType.VANILLA;
			}
			// Fall back to geometry UVs if vanilla UVs aren't valid
			if (uvType == UvType.VANILLA && (textureId == -1 || textureFace == -1))
				uvType = UvType.GEOMETRY;

			float[] faceUVs = modelUvs;
			if (customUvs) {
				modelOverride.fillCustomUvs(modelUvs, face);
				uvType = UvType.GEOMETRY;
			} else if (uvType == UvType.VANILLA) {
				computeFaceUvsInline(faceUVs, model, textureFace, triangleA, triangleB, triangleC, null);
			} else if (uvType != UvType.GEOMETRY) {
				faceOverride.fillUvsForFace(faceUVs, model, preOrientation, uvType, face, workingSpace);
			} else {
				faceUVs = GEOMETRY_UVS;
			}

			final int materialData = material.packMaterialData(faceOverride, uvType, false);
			final boolean flatNormals = !modelHasNormals || faceOverride.flatNormals;
			final boolean undoFaceShading = plugin.configUndoVanillaShading && faceOverride.undoVanillaShading;

			final boolean shouldRotateNormals;
			boolean shouldCalculateFaceNormal;
			if (flatNormals || !plugin.configPreserveVanillaNormals && color3s[face] == -1) {
				shouldRotateNormals = false;
				shouldCalculateFaceNormal = true;
			} else {
				shouldRotateNormals = orientation != 0;
				shouldCalculateFaceNormal = (modelNormals[0] = xVertexNormals[triangleA]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[1] = yVertexNormals[triangleA]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[2] = zVertexNormals[triangleA]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[3] = xVertexNormals[triangleB]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[4] = yVertexNormals[triangleB]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[5] = zVertexNormals[triangleB]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[6] = xVertexNormals[triangleC]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[7] = yVertexNormals[triangleC]) == 0;
				shouldCalculateFaceNormal &= (modelNormals[8] = zVertexNormals[triangleC]) == 0;
			}

			if (shouldCalculateFaceNormal) {
				calculateFaceNormal(
					modelNormals,
					vx1, vy1, vz1,
					vx2, vy2, vz2,
					vx3, vy3, vz3
				);
			}

			if (undoFaceShading && !keepShading) {
				color1 = undoVanillaShading(color1, plugin.configLegacyGreyColors, modelNormals[0], modelNormals[1], modelNormals[2]);
				color2 = undoVanillaShading(color2, plugin.configLegacyGreyColors, modelNormals[3], modelNormals[4], modelNormals[5]);
				color3 = undoVanillaShading(color3, plugin.configLegacyGreyColors, modelNormals[6], modelNormals[7], modelNormals[8]);
			}

			if (shouldRotateNormals)
				rotateNormals(modelNormals, orientSin, orientCos);

			if (faceOverride.modifiesAlpha)
				transparency = 255 - faceOverride.modifyAlpha(255 - transparency);

			int depthBias = faceOverride.depthBias != -1 ? faceOverride.depthBias :
				bias == null ? 0 : bias[face] & 0xFF;
			final VertexWriteCache vb = writeCache.getVertexBuffer(material.hasTransparency || transparency != 0);
			final VertexWriteCache tb = writeCache.opaqueTex;

			// Check if we can reuse an existing model face to dedupe the amount of faces written
			int texturedFaceIdx = tb.findModelFace(color1, color2, color3, transparency, depthBias, materialData);
			if (texturedFaceIdx == -1)
				texturedFaceIdx = tb.putModelFace(color1, color2, color3, transparency, depthBias, materialData);

			vb.putVertex(
				vx1, vy1, vz1,
				faceUVs[0], faceUVs[1],
				packOct16(modelNormals[0], modelNormals[1], modelNormals[2]),
				texturedFaceIdx, false, modelIdx
			);

			vb.putVertex(
				vx2, vy2, vz2,
				faceUVs[4], faceUVs[5],
				packOct16(modelNormals[3], modelNormals[4], modelNormals[5]),
				texturedFaceIdx, false, modelIdx
			);

			vb.putVertex(
				vx3, vy3, vz3,
				faceUVs[8], faceUVs[9],
				packOct16(modelNormals[6], modelNormals[7], modelNormals[8]),
				texturedFaceIdx, false, modelIdx
			);

			if (faceOverride.doubleSidedFaces || material.doubleSidedFaces) {
				vb.putVertex(
					vx3, vy3, vz3,
					faceUVs[8], faceUVs[9],
					packOct16(-modelNormals[6], -modelNormals[7], -modelNormals[8]),
					texturedFaceIdx, true, modelIdx
				);

				vb.putVertex(
					vx2, vy2, vz2,
					faceUVs[4], faceUVs[5],
					packOct16(-modelNormals[3], -modelNormals[4], -modelNormals[5]),
					texturedFaceIdx, true, modelIdx
				);

				vb.putVertex(
					vx1, vy1, vz1,
					faceUVs[0], faceUVs[1],
					packOct16(-modelNormals[0], -modelNormals[1], -modelNormals[2]),
					texturedFaceIdx, true, modelIdx
				);
			}
			len += 3;
		}
		writeCache.release();
		return len;
	}

	public boolean preprocessTempModel(
		Projection proj,
		float[][] sceneFrustumPlanes,
		int[] faceDistances,
		PrimitiveCharArray visibleFaces,
		PrimitiveCharArray culledFaces,
		boolean isModelPartiallyVisible,
		ModelOverride modelOverride,
		Model model,
		boolean isPlayer,
		int orientation,
		float x, float y, float z
	) {
		final int vertexCount = model.getVerticesCount();

		final float[] verticesX = model.getVerticesX();
		final float[] verticesY = model.getVerticesY();
		final float[] verticesZ = model.getVerticesZ();

		final boolean[] visibility = isModelPartiallyVisible ? PooledArrayType.BOOL.borrow(vertexCount) : null;
		modelProjected = PooledArrayType.FLOAT.ensureCapacity(modelProjected, vertexCount * 3);

		if (modelOverride.rotate != 0)
			orientation = (int) (modelOverride.rotate * DEG_TO_JAU);

		// Identity orient, will result in no rotation
		float orientSinf = 0;
		float orientCosf = 1;

		if (orientation != 0) {
			orientation = mod(orientation, 2048);
			orientSinf = SINE[orientation] / 65536f;
			orientCosf = COSINE[orientation] / 65536f;
		}

		ensureVerticesAllocated(vertexCount);

		y += modelOverride.heightOffset;

		boolean shouldSort = true;
		boolean allVertsVisible = true;
		for (int v = 0; v < vertexCount; ++v) {
			float vertexX = verticesX[v];
			float vertexY = verticesY[v];
			float vertexZ = verticesZ[v];

			if (orientation != 0) {
				final float x0 = vertexX;
				vertexX = vertexZ * orientSinf + x0 * orientCosf;
				vertexZ = vertexZ * orientCosf - x0 * orientSinf;
			}

			vertexX += x;
			vertexY += y;
			vertexZ += z;

			proj.project(vertexX, vertexY, vertexZ, projected);

			if (isModelPartiallyVisible) {
				// Ignore near & far plane, only test against the side planes
				if (!(visibility[v] = HDUtils.isPointWithinFrustum(vertexX, vertexY, vertexZ, sceneFrustumPlanes, 4)))
					allVertsVisible = false;
			}

			final float pX = projected[0];
			final float pY = projected[1];
			float pZ = projected[2];

			// Vertex is behind the camera and therefore isn't visible
			if (pZ <= 0.0f) {
				if (pZ == 0.0f)
					pZ = -1e-6f; // Avoid division by zero
				if (isModelPartiallyVisible)
					visibility[v] = allVertsVisible = false;
			}

			int vertexOffset = v * 3;
			modelVertices[vertexOffset] = float16(vertexX - x);
			modelProjected[vertexOffset] = pX / pZ;

			modelVertices[vertexOffset + 1] = float16(vertexY - y);
			modelProjected[vertexOffset + 1] = pY / pZ;

			modelVertices[vertexOffset + 2] = float16(vertexZ - z);
			modelProjected[vertexOffset + 2] = pZ;

			shouldSort &= pZ >= 50;
		}

		visibleFaces.reset();
		culledFaces.reset();

		final int triangleCount = model.getFaceCount();
		visibleFaces.ensureCapacity(triangleCount);
		culledFaces.ensureCapacity(triangleCount);

		final int[] color3s = model.getFaceColors3();
		final int[] indices1 = model.getFaceIndices1();
		final int[] indices2 = model.getFaceIndices2();
		final int[] indices3 = model.getFaceIndices3();
		final byte[] transparencies = model.getFaceTransparencies();
		final short[] faceTextures = model.getFaceTextures();
		final byte[] textureFaces = model.getTextureFaces();

		final Material baseMaterial = modelOverride.material;
		final ModelOverride[] faceOverrides = modelOverride.faceOverrides;
		final Material textureMaterial = modelOverride.textureMaterial;

		final boolean isVanillaTextured = faceTextures != null;

		final int zero = (int) proj.project(x, y, z, projected)[2];
		final int radius = model.getRadius();
		final byte modelTransparency = model.getTransparency();

		int cachedVanillaTexturedId = -1;
		ModelOverride cachedVanillaTextureOverride = null;

		int cachedAhsl = -1;
		ModelOverride cachedAhslOverride = null;

		this.faceOverrides.ensureCapacity(triangleCount);
		this.faceMaterials.ensureCapacity(triangleCount);
		this.faceUVTypes.ensureCapacity(triangleCount);

		tempModelAlphaFaces = 0;
		for (char f = 0; f < triangleCount; f++) {
			if (color3s[f] == -2)
				continue;

			int transparency = readFaceTransparency(modelTransparency, transparencies, f);
			if (transparency == 255)
				continue;

			UvType uvType = UvType.GEOMETRY;
			Material material = baseMaterial;
			ModelOverride faceOverride = modelOverride;
			if (faceOverrides != null && f < faceOverrides.length) {
				faceOverride = faceOverrides[f];
				material = faceOverride.material;
			}

			final int textureId = isVanillaTextured ? faceTextures[f] : -1;
			if (faceOverride == modelOverride) {
				if (textureId != -1) {
					uvType = UvType.VANILLA;
					if (textureMaterial != Material.NONE) {
						material = textureMaterial;
					} else {
						material = materialManager.fromVanillaTexture(textureId);
						if (modelOverride.materialOverrides != null) {
							final var override = cachedVanillaTexturedId == textureId ?
								cachedVanillaTextureOverride :
								modelOverride.materialOverrides.get(material);
							cachedVanillaTexturedId = textureId;
							cachedVanillaTextureOverride = override;

							if (override != null) {
								faceOverride = override;
								material = faceOverride.textureMaterial;
							}
						}
					}
				} else if (modelOverride.colorOverrides != null) {
					final int ahsl = (0xFF - transparency) << 16 | model.getFaceColors1()[f];
					final var override = cachedAhsl == ahsl ?
						cachedAhslOverride :
						modelOverride.testColorOverrides(ahsl);
					cachedAhsl = ahsl;
					cachedAhslOverride = override;

					if (override != null) {
						faceOverride = override;
						material = faceOverride.material;
					}
				}
			}

			if (faceOverride.hide)
				continue;

			if (plugin.configHideFakeShadows && faceOverride.hideVanillaShadows && HDUtils.isBakedGroundShading(model, f))
				continue;

			if (material != Material.NONE) {
				uvType = faceOverride.uvType;
				if (textureId != -1 && faceOverride.retainVanillaUvs)
					uvType = UvType.VANILLA;
			}
			// Fall back to geometry UVs if vanilla UVs aren't valid
			if (uvType == UvType.VANILLA && (textureId == -1 || textureFaces == null || textureFaces[f] == -1))
				uvType = UvType.GEOMETRY;

			if (faceOverride.modifiesAlpha) {
				transparency = 255 - faceOverride.modifyAlpha(255 - transparency);
				if (transparency == 255)
					continue;
			}

			this.faceOverrides.set(f, faceOverride);
			this.faceMaterials.set(f, material);
			this.faceUVTypes.set(f, uvType);

			int offsetA = indices1[f];
			int offsetB = indices2[f];
			int offsetC = indices3[f];

			if (isModelPartiallyVisible && !allVertsVisible && !visibility[offsetA] && !visibility[offsetB] && !visibility[offsetC]) {
				// TODO: If a triangle is large enough to encompass the entire screen, this will need an additional plane test
				culledFaces.put(f);
				continue;
			}

			offsetA *= 3;
			offsetB *= 3;
			offsetC *= 3;

			// Face is completely behind the projection view
			final float aX = modelProjected[offsetA];
			final float aY = modelProjected[offsetA + 1];

			final float bX = modelProjected[offsetB];
			final float bY = modelProjected[offsetB + 1];

			final float cX = modelProjected[offsetC];
			final float cY = modelProjected[offsetC + 1];

			// back face culling
			if ((aX - bX) * (cY - bY) - (cX - bX) * (aY - bY) <= 0) {
				// Hide rogue black triangle which is part of some boot models
				if (isPlayer && color3s[f] == 2 &&
					verticesY[indices1[f]] == verticesY[indices2[f]] &&
					verticesY[indices1[f]] == verticesY[indices3[f]])
					continue;

				culledFaces.put(f);
				continue;
			}

			if (material.hasTransparency || transparency != 0)
				tempModelAlphaFaces++;

			// store distance for face sorting
			if (faceDistances != null) {
				if (shouldSort && (isPlayer || material.hasTransparency || transparency != 0)) {
					final float aZ = modelProjected[offsetA + 2];
					final float bZ = modelProjected[offsetB + 2];
					final float cZ = modelProjected[offsetC + 2];

					faceDistances[f] = radius + ((int) ((aZ + bZ + cZ) / 3.0f) - zero);
				} else {
					faceDistances[f] = Integer.MIN_VALUE;
				}
			}

			visibleFaces.put(f);
		}

		PooledArrayType.BOOL.release(visibility);

		return shouldSort;
	}

	// temp draw
	public void uploadTempModel(
		PrimitiveCharArray faces,
		Model model,
		ModelOverride modelOverride,
		float x, float y, float z,
		int preOrientation,
		int orientation,
		int opaqueModelIdx,
		int alphaModelIdx,
		boolean isShadow,
		DynamicModelVAO.View opaqueView,
		DynamicModelVAO.View alphaView
	) {
		if (writeCache == null)
			writeCache = new VertexWriteCache.Collection();
		writeCache.setOutputBuffers(opaqueView.vbo, alphaView.vbo, opaqueView.tboF, alphaView.tboF);

		final int[] indices1 = model.getFaceIndices1();
		final int[] indices2 = model.getFaceIndices2();
		final int[] indices3 = model.getFaceIndices3();

		final short[] unlitFaceColors = plugin.configUnlitFaceColors ? model.getUnlitFaceColors() : null;
		final int[] color1s = model.getFaceColors1();
		final int[] color2s = model.getFaceColors2();
		final int[] color3s = model.getFaceColors3();

		final int[] xVertexNormals = model.getVertexNormalsX();
		final int[] yVertexNormals = model.getVertexNormalsY();
		final int[] zVertexNormals = model.getVertexNormalsZ();

		final byte[] transparencies = model.getFaceTransparencies();
		final short[] faceTextures = model.getFaceTextures();
		final byte[] textureFaces = model.getTextureFaces();
		final byte[] bias = model.getFaceBias();
		final int[] faceNormals = isShadow ? EMPTY_NORMALS : modelNormals;
		final boolean customUvs = modelOverride.hasCustomUvs(model);

		final int faceCount = model.getFaceCount();
		final boolean hasBias = bias != null;
		final boolean modelHasNormals =
			model.getVertexNormalsX() != null &&
			model.getVertexNormalsY() != null &&
			model.getVertexNormalsZ() != null;

		final byte overrideAmount = model.getOverrideAmount();
		final byte overrideHue = model.getOverrideHue();
		final byte overrideSat = model.getOverrideSaturation();
		final byte overrideLum = model.getOverrideLuminance();
		final byte modelTransparency = model.getTransparency();

		final boolean isVanillaTextured = faceTextures != null;

		int orientSin = 0;
		int orientCos = 0;
		if (orientation != 0) {
			orientation = mod(orientation, 2048);
			orientSin = SINE[orientation];
			orientCos = COSINE[orientation];
		}

		for (int f = 0; f < faces.length; ++f) {
			final int face = faces.array[f];
			if (face >= faceCount)
				continue;

			int color1 = color1s[face];
			int color2 = color2s[face];
			int color3 = color3s[face];

			if (unlitFaceColors != null)
				color1 = color2 = color3 = unlitFaceColors[face] & 0xFFFF;
			else if (color3 == -1)
				color2 = color3 = color1;

			int transparency = readFaceTransparency(modelTransparency, transparencies, face);
			final int textureFace = textureFaces != null ? textureFaces[face] : -1;
			final int textureId = isVanillaTextured ? faceTextures[face] : -1;
			final Material material = faceMaterials.get(face);
			final ModelOverride faceOverride = faceOverrides.get(face);
			UvType uvType = faceUVTypes.get(face);

			if (textureId != -1 || material.vanillaTextureIndex != -1)
				color1 = color2 = color3 = 90;

			if (faceOverride.modifiesColor) {
				color1 = faceOverride.modifyColor(color1);
				color2 = faceOverride.modifyColor(color2);
				color3 = faceOverride.modifyColor(color3);
			}

			final int triangleA = indices1[face];
			final int vertexOffsetA = triangleA * 3;

			final int triangleB = indices2[face];
			final int vertexOffsetB = triangleB * 3;

			final int triangleC = indices3[face];
			final int vertexOffsetC = triangleC * 3;

			float[] faceUVs = modelUvs;
			if (customUvs) {
				modelOverride.fillCustomUvs(faceUVs, face);
				uvType = UvType.GEOMETRY;
			} else if (uvType == UvType.VANILLA) {
				computeFaceUvsInline(faceUVs, model, textureFace, triangleA, triangleB, triangleC, modelProjected);
			} else if (uvType != UvType.GEOMETRY) {
				faceOverride.fillUvsForFace(faceUVs, model, preOrientation, uvType, face, workingSpace);
			} else {
				faceUVs = GEOMETRY_UVS;
			}

			final int materialData = material.packMaterialData(faceOverride, uvType, false);
			final boolean flatNormals = !modelHasNormals || faceOverride.flatNormals;
			final boolean undoFaceShading = plugin.configUndoVanillaShading && faceOverride.undoVanillaShading;

			if (!isShadow) {
				final boolean shouldRotateNormals;
				boolean shouldCalculateFaceNormal;
				if (flatNormals || !plugin.configPreserveVanillaNormals && color3s[face] == -1) {
					shouldRotateNormals = false;
					shouldCalculateFaceNormal = true;
				} else {
					shouldRotateNormals = orientation != 0;
					shouldCalculateFaceNormal = (faceNormals[0] = xVertexNormals[triangleA]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[1] = yVertexNormals[triangleA]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[2] = zVertexNormals[triangleA]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[3] = xVertexNormals[triangleB]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[4] = yVertexNormals[triangleB]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[5] = zVertexNormals[triangleB]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[6] = xVertexNormals[triangleC]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[7] = yVertexNormals[triangleC]) == 0;
					shouldCalculateFaceNormal &= (faceNormals[8] = zVertexNormals[triangleC]) == 0;
				}

				if (shouldCalculateFaceNormal)
					calculateFaceNormalFp16(faceNormals, modelVertices, vertexOffsetA, vertexOffsetB, vertexOffsetC);

				if (undoFaceShading && material.vanillaTextureIndex == -1) {
					color1 = undoVanillaShading(color1, plugin.configLegacyGreyColors, faceNormals[0], faceNormals[1], faceNormals[2]);
					color2 = undoVanillaShading(color2, plugin.configLegacyGreyColors, faceNormals[3], faceNormals[4], faceNormals[5]);
					color3 = undoVanillaShading(color3, plugin.configLegacyGreyColors, faceNormals[6], faceNormals[7], faceNormals[8]);
				}

				if (shouldRotateNormals && !shouldCalculateFaceNormal)
					rotateNormals(faceNormals, orientSin, orientCos);
			}

			// HSL override is not applied to textured faces
			if (overrideAmount > 0 && textureId == -1 && material.vanillaTextureIndex == -1) {
				color1 = interpolateHSL(color1, overrideHue, overrideSat, overrideLum, overrideAmount);
				color2 = interpolateHSL(color2, overrideHue, overrideSat, overrideLum, overrideAmount);
				color3 = interpolateHSL(color3, overrideHue, overrideSat, overrideLum, overrideAmount);
			}

			if (faceOverride.modifiesAlpha)
				transparency = 255 - faceOverride.modifyAlpha(255 - transparency);

			final int depthBias = faceOverride.depthBias != -1 ? faceOverride.depthBias :
				hasBias ? bias[face] & 0xFF : 0;
			final boolean hasAlpha = material.hasTransparency || transparency != 0;

			final VertexWriteCache vb = writeCache.getVertexBuffer(hasAlpha);
			final VertexWriteCache tb = writeCache.getTextureBuffer(hasAlpha);

			final int modelIdx = hasAlpha ? alphaModelIdx : opaqueModelIdx;
			tb.putModelFace(color1, color2, color3, transparency, depthBias, materialData);

			final int octNormalA = isShadow ? ZERO_NORMAL_OCT : packOct16(faceNormals[0], faceNormals[1], faceNormals[2]);
			final int octNormalB = isShadow ? ZERO_NORMAL_OCT : packOct16(faceNormals[3], faceNormals[4], faceNormals[5]);
			final int octNormalC = isShadow ? ZERO_NORMAL_OCT : packOct16(faceNormals[6], faceNormals[7], faceNormals[8]);

			vb.putDynamicTriangle(
				modelVertices,
				vertexOffsetA, vertexOffsetB, vertexOffsetC,
				octNormalA, octNormalB, octNormalC,
				faceUVs, modelIdx
			);
		}

		writeCache.release();
	}

	public void estimateZoneGapFillers(ZoneSceneContext ctx, Zone zone, int mzx, int mzz) {
		int basex = (mzx - (ctx.sceneOffset >> 3)) << 10;
		int basez = (mzz - (ctx.sceneOffset >> 3)) << 10;

		for (int xoff = 0; xoff < CHUNK_SIZE; ++xoff) {
			for (int zoff = 0; zoff < CHUNK_SIZE; ++zoff) {
				int tileExX = (mzx << 3) + xoff;
				int tileExY = (mzz << 3) + zoff;
				int faces = processGapTile(ctx, tileExX, tileExY, null, basex, basez, false);
				if (faces > 0) {
					zone.hasGapFiller = true;
					zone.sizeO += faces;
					zone.sizeF += faces;
				}
			}
		}
	}

	public void uploadZoneGapFillers(
		ZoneSceneContext ctx,
		int mzx,
		int mzz,
		GpuIntBuffer vb,
		GpuIntBuffer fb
	) {
		assert vb != null && fb != null;
		if (writeCache == null)
			writeCache = new VertexWriteCache.Collection();
		writeCache.setOutputBuffers(vb, vb, fb, zoneTboFI, zoneTboFI);
		lastTerrainFaceIdx = -1;

		int basex = (mzx - (ctx.sceneOffset >> 3)) << 10;
		int basez = (mzz - (ctx.sceneOffset >> 3)) << 10;
		Material blackMaterial = materialManager.getMaterial("BLACK");

		for (int xoff = 0; xoff < CHUNK_SIZE; ++xoff) {
			for (int zoff = 0; zoff < CHUNK_SIZE; ++zoff) {
				int tileExX = (mzx << 3) + xoff;
				int tileExY = (mzz << 3) + zoff;
				processGapTile(ctx, tileExX, tileExY, blackMaterial, basex, basez, true);
			}
		}
		writeCache.release();
	}

	/**
	 * @return face count if the tile should be gap-filled, otherwise 0
	 */
	private int processGapTile(
		ZoneSceneContext ctx,
		int tileExX,
		int tileExY,
		@Nullable Material blackMaterial,
		int basex,
		int basez,
		boolean shouldUpload
	) {
		assert tileExX >= 0 && tileExY >= 0 && tileExX < EXTENDED_SCENE_SIZE && tileExY < EXTENDED_SCENE_SIZE;
		assert ctx.sceneBase != null;

		// Skip tiles along the scene boundary, which are always empty
		if (tileExX == 0 || tileExX == EXTENDED_SCENE_SIZE - 1 ||
			tileExY == 0 || tileExY == EXTENDED_SCENE_SIZE - 1)
			return 0;

		if (ctx.currentArea != null) {
			ctx.extendedSceneToWorld(tileExX, tileExY, 0, worldPos);
			if (!ctx.currentArea.containsPoint(worldPos))
				return 0;
		}

		Tile tile = tiles[0][tileExX][tileExY];

		SceneTilePaint paint;
		SceneTileModel model = null;
		int renderLevel = 0;
		if (tile != null) {
			renderLevel = tile.getRenderLevel();
			paint = tile.getSceneTilePaint();
			model = tile.getSceneTileModel();

			if (model == null) {
				boolean hasTilePaint = paint != null && paint.getNeColor() != HIDDEN_HSL;
				if (!hasTilePaint) {
					tile = tile.getBridge();
					if (tile != null) {
						renderLevel = tile.getRenderLevel();
						paint = tile.getSceneTilePaint();
						model = tile.getSceneTileModel();
						hasTilePaint = paint != null && paint.getNeColor() != HIDDEN_HSL;
					}
				}

				if (hasTilePaint)
					return 0;
			}
		}

		if (shouldUpload) {
			assert tileHeights != null && blackMaterial != null;
			if (model != null) {
				uploadCustomTileModel(tile, model, blackMaterial, basex, basez);
			} else {
				uploadCustomTilePaint(ctx, tileExX, tileExY, renderLevel, blackMaterial, basex, basez);
			}
		}

		return model == null ? 2 : model.getFaceX().length;
	}

	private void uploadCustomTileModel(Tile tile, SceneTileModel model, Material material, int basex, int basez) {
		int tileZ = tile.getRenderLevel();
		int packedMaterial = material.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, false);
		int terrainData = HDUtils.packTerrainData(true, 0, WaterType.NONE, tileZ);

		final int[] faceX = model.getFaceX();
		final int[] faceY = model.getFaceY();
		final int[] faceZ = model.getFaceZ();
		final int[] vertexX = model.getVertexX();
		final int[] vertexY = model.getVertexY();
		final int[] vertexZ = model.getVertexZ();
		final int[] triangleColorA = model.getTriangleColorA();

		for (int face = 0; face < faceX.length; ++face) {
			if (triangleColorA[face] != HIDDEN_HSL)
				continue;

			int v0 = faceX[face];
			int v1 = faceY[face];
			int v2 = faceZ[face];

			putTerrainTriangle(
				0, 0, 0,
				packedMaterial, terrainData,
				vertexX[v0] - basex, vertexY[v0], vertexZ[v0] - basez, 0, 0,
				vertexX[v1] - basex, vertexY[v1], vertexZ[v1] - basez, 0, 0,
				vertexX[v2] - basex, vertexY[v2], vertexZ[v2] - basez, 0, 0
			);
		}
	}

	private void uploadCustomTilePaint(
		SceneContext ctx,
		int tileExX,
		int tileExY,
		int tileZ,
		Material material,
		int zoneBasex,
		int zoneBasez
	) {
		int swHeight = tileHeights[tileZ][tileExX][tileExY];
		int seHeight = tileHeights[tileZ][tileExX + 1][tileExY];
		int neHeight = tileHeights[tileZ][tileExX + 1][tileExY + 1];
		int nwHeight = tileHeights[tileZ][tileExX][tileExY + 1];
		int terrainData = HDUtils.packTerrainData(true, 0, WaterType.NONE, tileZ);
		int packedMaterial = material.packMaterialData(ModelOverride.NONE, UvType.GEOMETRY, false);

		int x = (tileExX - ctx.sceneOffset) * LOCAL_TILE_SIZE - zoneBasex;
		int z = (tileExY - ctx.sceneOffset) * LOCAL_TILE_SIZE - zoneBasez;
		putTerrainTriangle(
			0, 0, 0,
			packedMaterial, terrainData,
			x + LOCAL_TILE_SIZE, neHeight, z + LOCAL_TILE_SIZE, 0, 0,
			x, nwHeight, z + LOCAL_TILE_SIZE, 1, 0,
			x + LOCAL_TILE_SIZE, seHeight, z, 0, 1
		);
		putTerrainTriangle(
			0, 0, 0,
			packedMaterial, terrainData,
			x, swHeight, z, 1, 1,
			x + LOCAL_TILE_SIZE, seHeight, z, 0, 1,
			x, nwHeight, z + LOCAL_TILE_SIZE, 1, 0
		);
	}

	private void putTerrainTriangle(
		int colorA,
		int colorB,
		int colorC,
		int packedMaterial,
		int terrainData,
		int x0, int y0, int z0, float u0, float v0,
		int x1, int y1, int z1, float u1, float v1,
		int x2, int y2, int z2, float u2, float v2
	) {
		final var vb = writeCache.getVertexBuffer();
		final var tb = writeCache.getTextureBuffer();

		// Reuse the previous face index if the face data is unchanged
		int faceIdx = lastTerrainFaceIdx;
		if (faceIdx == -1 ||
			colorA != lastTerrainFaceColorA ||
			colorB != lastTerrainFaceColorB ||
			colorC != lastTerrainFaceColorC ||
			packedMaterial != lastTerrainFaceMaterial ||
			terrainData != lastTerrainFaceTerrainData
		) {
			faceIdx = tb.putStaticFace(
				colorA, colorB, colorC,
				packedMaterial, packedMaterial, packedMaterial,
				terrainData, terrainData, terrainData
			);
			lastTerrainFaceIdx = faceIdx;
			lastTerrainFaceColorA = colorA;
			lastTerrainFaceColorB = colorB;
			lastTerrainFaceColorC = colorC;
			lastTerrainFaceMaterial = packedMaterial;
			lastTerrainFaceTerrainData = terrainData;
		}

		vb.putVertex(x0, y0, z0, u0, v0, packOct16(0, -1, 0), faceIdx, false);
		vb.putVertex(x1, y1, z1, u1, v1, packOct16(0, -1, 0), faceIdx, false);
		vb.putVertex(x2, y2, z2, u2, v2, packOct16(0, -1, 0), faceIdx, false);
	}

	public static void calculateFaceNormalFp16(int[] out, short[] modelVertices, int offsetA, int offsetB, int offsetC) {
		calculateFaceNormal(out,
			unpackFloat16(modelVertices[offsetA]), unpackFloat16(modelVertices[offsetA + 1]), unpackFloat16(modelVertices[offsetA + 2]),
			unpackFloat16(modelVertices[offsetB]), unpackFloat16(modelVertices[offsetB + 1]), unpackFloat16(modelVertices[offsetB + 2]),
			unpackFloat16(modelVertices[offsetC]), unpackFloat16(modelVertices[offsetC + 1]), unpackFloat16(modelVertices[offsetC + 2])
		);
	}

	public static void calculateFaceNormalInt(
		int[] out,
		int vx1, int vy1, int vz1,
		int vx2, int vy2, int vz2,
		int vx3, int vy3, int vz3
	) {
		calculateFaceNormal(out,
			Float.intBitsToFloat(vx1), Float.intBitsToFloat(vy1), Float.intBitsToFloat(vz1),
			Float.intBitsToFloat(vx2), Float.intBitsToFloat(vy2), Float.intBitsToFloat(vz2),
			Float.intBitsToFloat(vx3), Float.intBitsToFloat(vy3), Float.intBitsToFloat(vz3)
		);
	}

	public static void calculateFaceNormal(
		int[] out,
		float vx1, float vy1, float vz1,
		float vx2, float vy2, float vz2,
		float vx3, float vy3, float vz3
	) {
		float e0_x = vx2 - vx1;
		float e0_y = vy2 - vy1;
		float e0_z = vz2 - vz1;

		float e1_x = vx3 - vx1;
		float e1_y = vy3 - vy1;
		float e1_z = vz3 - vz1;

		float nx = e0_y * e1_z - e0_z * e1_y;
		float ny = e0_z * e1_x - e0_x * e1_z;
		float nz = e0_x * e1_y - e0_y * e1_x;

		float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
		nx /= length;
		ny /= length;
		nz /= length;

		out[0] = out[3] = out[6] = (int) (nx * 2048);
		out[1] = out[4] = out[7] = (int) (ny * 2048);
		out[2] = out[5] = out[8] = (int) (nz * 2048);
	}

	public static int interpolateHSL(int hsl, byte hue2, byte sat2, byte lum2, byte lerp) {
		int hue = hsl >> 10 & 63;
		int sat = hsl >> 7 & 7;
		int lum = hsl & 127;
		int lerpInt = lerp & 255;
		if (hue2 != -1)
			hue += lerpInt * (hue2 - hue) >> 7;
		if (sat2 != -1)
			sat += lerpInt * (sat2 - sat) >> 7;
		if (lum2 != -1)
			lum += lerpInt * (lum2 - lum) >> 7;
		return (hue << 10 | sat << 7 | lum) & 65535;
	}

	private static void computeFaceUvsInline(
		float[] out,
		Model model,
		int textureFace,
		int a,
		int b,
		int c,
		@Nullable float[] projected
	) {
		assert textureFace != -1;
		int tf = textureFace & 0xFF;
		int o = model.getTexIndices1()[tf];
		int u = model.getTexIndices2()[tf];
		int v = model.getTexIndices3()[tf];
		// Only different triangles may actually require texture projection
		if (a == o && b == u && c == v) {
			copyTo(out, GEOMETRY_UVS);
			return;
		}

		float[] xs = model.getVerticesX(), ys = model.getVerticesY(), zs = model.getVerticesZ();
		float ox = xs[o], oy = ys[o], oz = zs[o];
		float ux = xs[u], uy = ys[u], uz = zs[u];
		float vx = xs[v], vy = ys[v], vz = zs[v];
		if (projected != null) {
			// Reconstruct the texture plane prior to the perspective divide
			oz = projected[o * 3 + 2];
			ox = projected[o * 3] * oz;
			oy = projected[o * 3 + 1] * oz;
			uz = projected[u * 3 + 2];
			ux = projected[u * 3] * uz;
			uy = projected[u * 3 + 1] * uz;
			vz = projected[v * 3 + 2];
			vx = projected[v * 3] * vz;
			vy = projected[v * 3 + 1] * vz;
		}
		ux -= ox;
		uy -= oy;
		uz -= oz;
		vx -= ox;
		vy -= oy;
		vz -= oz;
		float nx = uy * vz - uz * vy;
		float ny = uz * vx - ux * vz;
		float nz = ux * vy - uy * vx;
		float normalSquared = nx * nx + ny * ny + nz * nz;
		if (normalSquared == 0) {
			copyTo(out, GEOMETRY_UVS);
			return;
		}

		float uX, uY, uZ, vX, vY, vZ;
		if (projected == null) {
			uX = vy * nz - vz * ny;
			uY = vz * nx - vx * nz;
			uZ = vx * ny - vy * nx;
			vX = ny * uz - nz * uy;
			vY = nz * ux - nx * uz;
			vZ = nx * uy - ny * ux;
		} else {
			// For texture vertices A, B, C and camera ray r:
			// U = dot(C * A, r) / dot(normal, r)
			// V = dot(A * B, r) / dot(normal, r)
			uX = vy * oz - vz * oy;
			uY = vz * ox - vx * oz;
			uZ = vx * oy - vy * ox;
			vX = oy * uz - oz * uy;
			vY = oz * ux - ox * uz;
			vZ = ox * uy - oy * ux;
		}
		for (int i = 0; i < 3; i++) {
			int vertex = i == 0 ? a : i == 1 ? b : c;
			float x, y, z, denominator;
			if (projected == null) {
				x = xs[vertex] - ox;
				y = ys[vertex] - oy;
				z = zs[vertex] - oz;
				denominator = normalSquared;
			} else {
				x = projected[vertex * 3];
				y = projected[vertex * 3 + 1];
				z = 1;
				denominator = nx * x + ny * y + nz;
				// Nearly parallel rays have no stable texture projection
				if (denominator * denominator <= 1e-12f * normalSquared * (x * x + y * y + 1)) {
					copyTo(out, GEOMETRY_UVS);
					return;
				}
			}
			float uvU = (uX * x + uY * y + uZ * z) / denominator;
			float uvV = (vX * x + vY * y + vZ * z) / denominator;
			if (projected != null && (abs(uvU) > MAX_FLOAT16 || abs(uvV) > MAX_FLOAT16)) {
				copyTo(out, GEOMETRY_UVS);
				return;
			}
			out[i * 4] = uvU;
			out[i * 4 + 1] = uvV;
			out[i * 4 + 2] = 0;
		}
	}

	public static int undoVanillaShading(
		int color, boolean legacyGreyColors,
		int nx, int ny, int nz
	) {
		return undoVanillaShading(color, legacyGreyColors, nx * nx + ny * ny + nz * nz, nx + ny + nz);
	}

	public static int undoVanillaShading(
		int color, boolean legacyGreyColors,
		float nx, float ny, float nz
	) {
		return undoVanillaShading(color, legacyGreyColors, nx * nx + ny * ny + nz * nz, nx + ny + nz);
	}

	private static int undoVanillaShading(
		int color, boolean legacyGreyColors,
		float len, float norm
	) {
		//int h = color >> 10 & 0x3F; Unused only S & L need unpacking
		int s = (color >> 7) & 0x7;
		int l = color & 0x7F;

		// Approximately invert vanilla shading by brightening vertices that were likely darkened by vanilla based on
		// vertex normals. This process is error-prone, as not all models are lit by vanilla with the same light
		// direction, and some models even have baked lighting built into the model itself. In some cases, increasing
		// brightness in this way leads to overly bright colors, so we are forced to cap brightness at a relatively
		// low value for it to look acceptable in most cases.
		final float colorAdjust = BASE_LIGHTEN - l + (l < IGNORE_LOW_LIGHTNESS ? 0f : (l - IGNORE_LOW_LIGHTNESS) * LIGHTNESS_MULTIPLIER);

		// Normals are currently unrotated, so we don't need to do any rotation for this
		if (len > 0f) {
			final float invLen = rcp(sqrt(len));
			final float lightDotNormal = norm * 0.57735026f * invLen;
			if (lightDotNormal > 0f)
				l += (int) (lightDotNormal * colorAdjust);
		}

		// Clamp brightness as detailed above
		l = min(l, legacyGreyColors ? 55 : getMaxBrightness(s));

		// Preserve H, replace S & L
		return (color & 0xFC00) | (s << 7) | l;
	}

	private static int getMaxBrightness(int s) {
		// MAX_BRIGHTNESS_LOOKUP_TABLE
		// [127, 61, 59, 57, 56, 56, 55, 55]
		switch (s) {
			case 0:
				return 127;
			case 1:
				return 61;
			case 2:
				return 59;
			case 3:
				return 57;
			case 4:
			case 5:
				return 56;
			default:
				return 55;
		}
	}

	public static int readFaceTransparency(byte modelTransparency, byte[] transparencies, int f) {
		// Based on https://github.com/runelite/runelite/commit/a88ac64d5a154020cdc21612fc0f1eb32aa8d0f8#diff-2495d11499767f573d041baf080ee6b50dddd325e37b34a402f4c23efc3c2324R464-R478
		if (modelTransparency == -1)
			return 255;

		int faceTransparency = transparencies != null ? transparencies[f] & 0xFF : 0;
		if (faceTransparency >= 253) {
			// 253 & 254 are special faces like clickboxes which we don't want to render,
			// so force them to be 255 so that they are completely skipped
			return 255;
		}

		if (modelTransparency != 0) {
			assert (faceTransparency & 255) == faceTransparency;
			int t = modelTransparency & 255;
			int a = (253 - faceTransparency) * t >> 8;
			return faceTransparency + a;
		}

		return faceTransparency;
	}

	public static void rotateNormals(int[] normals, int orientSin, int orientCos) {
		int nx = normals[0], nz = normals[2];
		normals[0] = (nz * orientSin + nx * orientCos) >> 16;
		normals[2] = (nz * orientCos - nx * orientSin) >> 16;

		nx = normals[3];
		nz = normals[5];
		normals[3] = (nz * orientSin + nx * orientCos) >> 16;
		normals[5] = (nz * orientCos - nx * orientSin) >> 16;

		nx = normals[6];
		nz = normals[8];
		normals[6] = (nz * orientSin + nx * orientCos) >> 16;
		normals[8] = (nz * orientCos - nx * orientSin) >> 16;
	}

	public static int packOct16(int x, int y, int z) {
		if (x == 0 && y == 0 && z == 0)
			return ZERO_NORMAL_OCT;

		// Largest magnitude where 3 * LIMIT * 32767 + rounding still fits in an int
		final int INT_SAFE_LIMIT = 21845;
		if (isWithinMagnitude(x, INT_SAFE_LIMIT) && isWithinMagnitude(y, INT_SAFE_LIMIT) && isWithinMagnitude(z, INT_SAFE_LIMIT))
			return packOct16Int(x, y, z);

		// This should never be reached, but is here as safety in the rare case a normal is outside the safe limit
		return packOct16Long(x, y, z);
	}

	private static int packOct16Int(int x, int y, int z) {
		final int ax = abs(x);
		final int ay = abs(y);
		final int l1Norm = ax + ay + abs(z);

		final boolean sign = z > 0;
		final int u = sign ? ax : l1Norm - ay;
		final int v = sign ? ay : l1Norm - ax;

		final int half = l1Norm >> 1;
		final int ex = (u * 32767 + half) / l1Norm;
		final int ey = (v * 32767 + half) / l1Norm;

		return pack(x, y, ex, ey);
	}

	private static int packOct16Long(int x, int y, int z) {
		final long ax = abs((long) x);
		final long ay = abs((long) y);
		final long l1Norm = ax + ay + abs((long) z);

		final boolean sign = z > 0;
		final long u = sign ? ax : l1Norm - ay;
		final long v = sign ? ay : l1Norm - ax;

		final long half = l1Norm >> 1;
		final int ex = (int) ((u * 32767 + half) / l1Norm);
		final int ey = (int) ((v * 32767 + half) / l1Norm);

		return pack(x, y, ex, ey);
	}

	private static int pack(int x, int y, int ex, int ey) {
		if (x < 0) ex = -ex;
		if (y < 0) ey = -ey;
		return (ex & 0xFFFF) | (ey << 16);
	}

	@Override
	public void close() {
		clear();
		POOL.recycle(this);
	}
}
