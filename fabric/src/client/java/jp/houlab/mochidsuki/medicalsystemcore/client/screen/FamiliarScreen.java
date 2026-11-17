package jp.houlab.mochidsuki.medicalsystemcore.client.screen;

import jp.houlab.mochidsuki.medicalsystemcore.menu.FamiliarMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

/** 使い魔のバッグ。MedicalBagScreen と同じ見た目に、ヒントの ON/OFF ボタンを 1 つ加える。 */
public class FamiliarScreen extends AbstractContainerScreen<FamiliarMenu> {
    private static final Identifier TEXTURE =
            Identifier.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final int ROWS = 3;
    private static final int BUTTON_WIDTH = 64;
    private static final int BUTTON_HEIGHT = 12;

    private Button hintsButton;

    public FamiliarScreen(FamiliarMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title, 176, 114 + ROWS * 18);
        this.inventoryLabelY = this.imageHeight - 94;
    }

    @Override
    protected void init() {
        super.init();
        // タイトルの右(タイトルの下端の高さに収まる位置)
        this.hintsButton = addRenderableWidget(Button.builder(hintsLabel(), button -> {
            // ヒントの ON/OFF の切り替えはバニラのボタンクリックパケット(サーバーの FamiliarMenu#clickMenuButton)で行う
            this.minecraft.gameMode.handleInventoryButtonClick(this.menu.containerId, FamiliarMenu.BUTTON_TOGGLE_HINTS);
        }).bounds(this.leftPos + this.imageWidth - BUTTON_WIDTH - 4, this.topPos + 3, BUTTON_WIDTH, BUTTON_HEIGHT).build());
    }

    private Component hintsLabel() {
        return Component.translatable(menu.hintsEnabled()
                ? "gui.medicalsystemcore.familiar.hints_on"
                : "gui.medicalsystemcore.familiar.hints_off");
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // ラベルは DataSlot の同期値で切り替える
        this.hintsButton.setMessage(hintsLabel());
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int x = (this.width - this.imageWidth) / 2;
        int y = (this.height - this.imageHeight) / 2;
        // Upper part (title + container slots)
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, 0f, 0f, this.imageWidth, ROWS * 18 + 17, 256, 256);
        // Lower part (player inventory)
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y + ROWS * 18 + 17, 0f, 126f, this.imageWidth, 96, 256, 256);
    }
}
