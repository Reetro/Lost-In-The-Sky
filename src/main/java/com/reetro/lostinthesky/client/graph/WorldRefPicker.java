package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

/**
 * Picking a World Ref in the world: the editor is hidden (its menu stays open), the player right-clicks an entity or a
 * block, and the editor comes back with it set. Esc, or anything else trying to open a screen, cancels it and brings the
 * editor back. While picking, clicks do nothing else.
 */
public final class WorldRefPicker {
    /** How far it can pick, in blocks. */
    static final double RANGE = 64.0;
    private static final int HINT_TICKS = 20;

    @Nullable
    private static GraphScreen screen;
    @Nullable
    private static GraphVariable target;
    private static int ticks;

    private WorldRefPicker() {
    }

    /** Registered once, from {@code AiClient}. */
    public static void register() {
        NeoForge.EVENT_BUS.addListener(WorldRefPicker::onClick);
        NeoForge.EVENT_BUS.addListener(WorldRefPicker::onScreen);
        NeoForge.EVENT_BUS.addListener(WorldRefPicker::onTick);
    }

    static boolean isPicking(GraphScreen editor) {
        return screen == editor;
    }

    static void start(GraphScreen editor, GraphVariable value) {
        screen = editor;
        target = value;
        ticks = 0;
        Minecraft.getInstance().setScreen(null);
    }

    /** Back to the editor. */
    private static void finish() {
        GraphScreen editor = screen;
        screen = null;
        target = null;
        Minecraft.getInstance().gui.setOverlayMessage(Component.empty(), false);
        Minecraft.getInstance().setScreen(editor);
    }

    private static void onClick(InputEvent.InteractionKeyMappingTriggered event) {
        if (screen == null) {
            return;
        }
        event.setCanceled(true);
        event.setSwingHand(false);
        if (event.isUseItem()) {
            WorldRef picked = pickedThing();
            if (picked != null) {
                target.setWorldRef(picked);
                finish();
            }
        }
    }

    /** Esc (the pause menu), the inventory key and the like: back to the editor instead. */
    private static void onScreen(ScreenEvent.Opening event) {
        if (screen != null && event.getNewScreen() != screen) {
            event.setCanceled(true);
            finish();
        }
    }

    private static void onTick(ClientTickEvent.Post event) {
        if (screen == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.player.containerMenu != screen.getMenu()) {
            // The server closed the editor (too far from the controller): there's nothing to go back to.
            screen = null;
            target = null;
            if (minecraft.player != null) {
                minecraft.gui.setOverlayMessage(Component.translatable("gui.lost_in_the_sky.graph.pick_closed"), false);
            }
            return;
        }
        if (ticks++ % HINT_TICKS == 0) {
            minecraft.gui.setOverlayMessage(Component.translatable("gui.lost_in_the_sky.graph.pick_hint"), false);
        }
    }

    /** What the player is looking at, up to {@link #RANGE} away: the nearer of an entity and a block. */
    @Nullable
    static WorldRef pickedThing() {
        Minecraft minecraft = Minecraft.getInstance();
        Entity camera = minecraft.getCameraEntity();
        if (camera == null || minecraft.level == null) {
            return null;
        }
        float partialTick = minecraft.getTimer().getGameTimeDeltaPartialTick(true);
        Vec3 eye = camera.getEyePosition(partialTick);
        Vec3 look = camera.getViewVector(partialTick);
        Vec3 end = eye.add(look.scale(RANGE));
        BlockHitResult block = minecraft.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, camera));
        double blockDistance = block.getType() == HitResult.Type.MISS ? RANGE * RANGE : block.getLocation().distanceToSqr(eye);
        AABB reach = camera.getBoundingBox().expandTowards(look.scale(RANGE)).inflate(1.0);
        EntityHitResult entity = ProjectileUtil.getEntityHitResult(camera, eye, end, reach,
                found -> !found.isSpectator() && found.isPickable(), blockDistance);
        if (entity != null) {
            Entity hit = entity.getEntity();
            return WorldRef.entity(hit.getUUID(), hit.getName().getString());
        }
        if (block.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = block.getBlockPos();
            String name = minecraft.level.getBlockState(pos).getBlock().getName().getString();
            return new WorldRef(WorldRef.Kind.BLOCK, null, pos.getX(), pos.getY(), pos.getZ(), name);
        }
        return null;
    }

    /** For the Nearby list: whoever has the editor open. */
    static WorldRef me(Player player) {
        return WorldRef.entity(player.getUUID(), player.getName().getString());
    }
}
