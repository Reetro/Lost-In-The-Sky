package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Asks what to call the file. Replacing one takes a second press. */
final class ExportFileDialog extends GraphDialog {
    private final EditBox box;
    private final GraphFiles files;
    private final GraphModel graph;
    private final Consumer<String> saved;
    /** The name they've been warned is taken. */
    private String warned = "";

    ExportFileDialog(Font font, int screenWidth, int screenHeight, GraphFiles files, GraphModel graph, String name,
                     Consumer<String> saved) {
        super(font, Component.translatable("gui.lost_in_the_sky.graph.export_file"), screenWidth, screenHeight, 220, 90);
        this.files = files;
        this.graph = graph;
        this.saved = saved;
        box = textBox(GraphFiles.MAX_NAME, Component.translatable("gui.lost_in_the_sky.graph.file_name"));
        box.setFilter(GraphFiles::allowed);
        box.setValue(name);
        addButtons(new Component[]{Component.translatable("gui.lost_in_the_sky.graph.save")}, new Runnable[]{this::confirm});
    }

    @Override
    protected EditBox box() {
        return box;
    }

    @Override
    protected void confirm() {
        String name = box.getValue().strip();
        if (!GraphFiles.validName(name)) {
            problem(Component.translatable("gui.lost_in_the_sky.graph.problem.name"));
            return;
        }
        try {
            if (files.exists(name) && !name.equals(warned)) {
                warned = name;
                problem(Component.translatable("gui.lost_in_the_sky.graph.problem.exists"));
                return;
            }
            files.save(name, graph);
            saved.accept(name);
            close();
        } catch (IOException e) {
            LostInTheSky.LOGGER.warn("Couldn't save graph {}", name, e);
            problem(Component.translatable("gui.lost_in_the_sky.graph.problem.write"));
        }
    }

    @Override
    protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        box.render(graphics, mouseX, mouseY, partialTick);
    }
}
