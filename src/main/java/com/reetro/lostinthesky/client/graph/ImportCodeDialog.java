package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphFormat;
import com.reetro.lostinthesky.ai.graph.GraphFormatException;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Paste a code. If there's one on the clipboard, it's already in. */
final class ImportCodeDialog extends GraphDialog {
    private final EditBox box;
    private final Consumer<GraphModel> use;

    ImportCodeDialog(Font font, int screenWidth, int screenHeight, String clipboard, Consumer<GraphModel> use) {
        super(font, Component.translatable("gui.lost_in_the_sky.graph.import_code"), screenWidth, screenHeight, 260, 90);
        this.use = use;
        box = textBox(GraphFormat.MAX_CODE, Component.translatable("gui.lost_in_the_sky.graph.code"));
        addButtons(new Component[]{Component.translatable("gui.lost_in_the_sky.graph.import")}, new Runnable[]{this::confirm});
        try {
            GraphFormat.fromCode(clipboard);
            box.setValue(clipboard.replaceAll("\\s+", ""));
        } catch (GraphFormatException e) {
            // Something else.
        }
    }

    @Override
    protected EditBox box() {
        return box;
    }

    @Override
    protected void confirm() {
        try {
            use.accept(GraphFormat.fromCode(box.getValue()));
            close();
        } catch (GraphFormatException e) {
            problem(Component.translatable("gui.lost_in_the_sky.graph.problem." + e.reason().key()));
        }
    }

    @Override
    protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        box.render(graphics, mouseX, mouseY, partialTick);
    }
}
