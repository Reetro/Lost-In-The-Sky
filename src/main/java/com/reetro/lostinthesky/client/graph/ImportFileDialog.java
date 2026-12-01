package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.GraphFormatException;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import java.io.IOException;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Pick one of the player's files. */
final class ImportFileDialog extends GraphDialog {
    private static final int ROW = 12;
    private static final int LIST_COLOR = 0xFF14161D;
    private static final int HOVER = 0xFF3A4258;

    private final ScrollList list = new ScrollList(ROW);
    private final GraphFiles files;
    private final BiConsumer<String, GraphModel> use;
    private List<String> names = List.of();

    ImportFileDialog(Font font, int screenWidth, int screenHeight, GraphFiles files, BiConsumer<String, GraphModel> use) {
        super(font, Component.translatable("gui.lost_in_the_sky.graph.import_file"), screenWidth, screenHeight, 240, 180);
        this.files = files;
        this.use = use;
        addButtons(new Component[]{Component.translatable("gui.lost_in_the_sky.graph.open_folder"),
                Component.translatable("gui.lost_in_the_sky.graph.refresh")}, new Runnable[]{this::openFolder, this::refresh});
        list.setBounds(left + PADDING, contentTop(), right - PADDING, contentBottom());
        refresh();
    }

    private void openFolder() {
        try {
            Util.getPlatform().openPath(files.folder());
        } catch (IOException e) {
            cantRead("folder", e);
        }
    }

    private void refresh() {
        problem(null);
        try {
            names = files.list();
        } catch (IOException e) {
            names = List.of();
            cantRead("folder", e);
        }
        list.setRows(names.size());
    }

    private void cantRead(String what, IOException e) {
        LostInTheSky.LOGGER.warn("Couldn't read graph {}", what, e);
        problem(Component.translatable("gui.lost_in_the_sky.graph.problem.read"));
    }

    @Override
    protected void contentClicked(double mouseX, double mouseY, int button) {
        int row = button == 0 ? list.rowAt(mouseX, mouseY) : -1;
        if (row < 0) {
            return;
        }
        String name = names.get(row);
        try {
            use.accept(name, files.load(name));
            close();
        } catch (GraphFormatException e) {
            problem(Component.translatable("gui.lost_in_the_sky.graph.problem." + e.reason().key()));
        } catch (IOException e) {
            cantRead(name, e);
        }
    }

    @Override
    protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left + PADDING, contentTop(), right - PADDING, contentBottom(), LIST_COLOR);
        if (names.isEmpty()) {
            graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.no_files"), left + PADDING + 4,
                    contentTop() + 4, DIM_TEXT, false);
        }
        list.render(graphics, mouseX, mouseY, (row, x, y, rowRight, hovered) -> {
            if (hovered) {
                graphics.fill(x, y, rowRight, y + ROW, HOVER);
            }
            graphics.drawString(font, font.plainSubstrByWidth(names.get(row), rowRight - x - 8), x + 4, y + 2, TEXT, false);
        });
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double steps) {
        if (list.contains(mouseX, mouseY)) {
            list.mouseScrolled(steps);
        }
    }
}
