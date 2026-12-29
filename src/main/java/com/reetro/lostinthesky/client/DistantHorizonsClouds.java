package com.reetro.lostinthesky.client;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.CloudLayerPayload;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiBlockMaterial;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderableBoxGroup;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelUnloadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3d;
import com.seibel.distanthorizons.api.objects.render.DhApiRenderableBox;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * The cloud layers past the render distance, as a solid deck of boxes drawn by Distant Horizons with its far terrain,
 * so its far islands are hidden behind them (or show in front) as they should. Follows the camera. Only loaded with
 * Distant Horizons installed.
 */
final class DistantHorizonsClouds {
    /** Boxes this wide, out this far each way (blocks). */
    /** Each piece of deck is its own group, so the pieces in front of the sun or moon can be left out. */
    private static final int TILE = 512;
    private static final int REACH = 8192;

    /**
     * Every level Distant Horizons has loaded, with the deck put in it if any: in single player it loads the
     * overworld as its server's level, not a client one, and draws that one's far terrain.
     */
    private static final java.util.Map<IDhApiLevelWrapper, List<IDhApiRenderableBoxGroup>> LEVELS = new java.util.HashMap<>();
    private static volatile boolean warned;

    private DistantHorizonsClouds() {
    }

    static void init() {
        try {
            DhApi.events.bind(DhApiLevelLoadEvent.class, new DhApiLevelLoadEvent() {
                @Override
                public void onLevelLoad(DhApiEventParam<DhApiLevelLoadEvent.EventParam> event) {
                    IDhApiLevelWrapper loaded = event.value.levelWrapper;
                    Minecraft.getInstance().execute(() -> {
                        LEVELS.putIfAbsent(loaded, null);
                        rebuild(CloudLayerClient.clouds());
                    });
                }
            });
            DhApi.events.bind(DhApiLevelUnloadEvent.class, new DhApiLevelUnloadEvent() {
                @Override
                public void onLevelUnload(DhApiEventParam<DhApiLevelUnloadEvent.EventParam> event) {
                    Minecraft.getInstance().execute(() -> LEVELS.remove(event.value.levelWrapper));
                }
            });
        } catch (RuntimeException | LinkageError e) {
            warn(e);
        }
    }

    /** The cloud layers changed (joined a level, changed dimension). */
    static void changed(List<CloudLayerPayload.Cloud> clouds) {
        Minecraft.getInstance().execute(() -> rebuild(clouds));
    }

    private static void rebuild(List<CloudLayerPayload.Cloud> clouds) {
        String dimension = Minecraft.getInstance().level == null ? null
                : Minecraft.getInstance().level.dimension().location().toString();
        for (java.util.Map.Entry<IDhApiLevelWrapper, List<IDhApiRenderableBoxGroup>> entry : LEVELS.entrySet()) {
            IDhApiLevelWrapper level = entry.getKey();
            try {
                if (entry.getValue() != null) {
                    for (IDhApiRenderableBoxGroup group : entry.getValue()) {
                        level.getRenderRegister().remove(group.getId());
                    }
                    entry.setValue(null);
                }
                // Only the level the player is in (the layers are that level's).
                if (clouds.isEmpty() || dimension == null || !dimension.equals(level.getDimensionName())
                        || DhApi.Delayed.customRenderObjectFactory == null || level.getRenderRegister() == null) {
                    continue;
                }
                List<IDhApiRenderableBoxGroup> made = deck(clouds);
                for (IDhApiRenderableBoxGroup group : made) {
                    level.getRenderRegister().add(group);
                }
                entry.setValue(made);
            } catch (RuntimeException | LinkageError e) {
                warn(e);
            }
        }
    }

    /**
     * The deck: a piece per {@link #TILE}-block square out to {@link #REACH} each way, kept round the camera a whole tile
     * at a time (so it doesn't shimmer); a piece in front of the sun or moon ({@link LowSky#hides}) isn't drawn.
     */
    private static List<IDhApiRenderableBoxGroup> deck(List<CloudLayerPayload.Cloud> clouds) {
        List<IDhApiRenderableBoxGroup> groups = new ArrayList<>();
        for (CloudLayerPayload.Cloud cloud : clouds) {
            Color color = new Color(cloud.farColor() >> 16 & 0xFF, cloud.farColor() >> 8 & 0xFF, cloud.farColor() & 0xFF);
            int bottom = cloud.base();
            int top = cloud.base() + cloud.thickness();
            for (int x = -REACH; x < REACH; x += TILE) {
                for (int z = -REACH; z < REACH; z += TILE) {
                    int offsetX = x;
                    int offsetZ = z;
                    List<DhApiRenderableBox> boxes = List.of(new DhApiRenderableBox(new DhApiVec3d(0, bottom, 0),
                            new DhApiVec3d(TILE, top, TILE), color, EDhApiBlockMaterial.SNOW));
                    IDhApiRenderableBoxGroup made = DhApi.Delayed.customRenderObjectFactory.createRelativePositionedGroup(
                            LostInTheSky.MODID + ":cloud_layers", new DhApiVec3d(0, 0, 0), boxes);
                    made.setSkyLight(15);
                    made.setSsaoEnabled(false);
                    // Every face as bright as the next (a cloud's underside isn't in shadow), as Distant Horizons' own clouds are.
                    made.setShading(com.seibel.distanthorizons.api.objects.render.DhApiRenderableBoxGroupShading.getUnshaded());
                    made.setPreRenderFunc(param -> {
                        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
                        double originX = Math.floor(camera.x / TILE) * TILE + offsetX;
                        double originZ = Math.floor(camera.z / TILE) * TILE + offsetZ;
                        made.setOriginBlockPos(new DhApiVec3d(originX, 0, originZ));
                        made.setActive(!LowSky.hides(camera.x, camera.y, camera.z, originX + TILE / 2.0, originZ + TILE / 2.0,
                                TILE / 2.0, bottom, top));
                    });
                    groups.add(made);
                }
            }
        }
        return groups;
    }

    private static void warn(Throwable e) {
        if (!warned) {
            warned = true;
            LostInTheSky.LOGGER.warn("[Lost in the Sky] can't draw the cloud layers in Distant Horizons' far terrain: {}", e.toString());
        }
    }
}
