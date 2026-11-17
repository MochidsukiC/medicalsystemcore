package jp.houlab.mochidsuki.medicalsystemcore.menu;

import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarData;
import jp.houlab.mochidsuki.medicalsystemcore.item.ModItems;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.function.IntSupplier;

/**
 * 使い魔のバッグ(27 スロット)。手に持つアイテムには紐付かない。
 * 中身はサーバー側のプレイヤーの attachment FAMILIAR_DATA を元にし、変更のたびに書き戻す(MedicalBagMenu と同じ方式)。
 * クライアント側は data が null で、中身・ヒント設定・raw スロットはサーバーからの同期で受け取る。
 *
 * <p>読めずに raw のまま保持されているスロット(FamiliarData 参照)は操作不可。
 * DataSlot は 16 bit で送られるため、27 bit のマスクは 2 つに分けて同期し、クライアントの予測も同じ表示になるようにする。</p>
 */
public class FamiliarMenu extends AbstractContainerMenu {
    private static final int SLOT_COUNT = FamiliarData.SLOT_COUNT;
    /** 通知ボタン番号: ヒントの ON/OFF を切り替える(clickMenuButton)。 */
    public static final int BUTTON_TOGGLE_HINTS = 0;
    private static final int RAW_LOW_BITS = 14;

    private final @Nullable FamiliarData data;
    private final SimpleContainer container;
    private final DataSlot hintsSlot;
    private final DataSlot rawLowSlot;
    private final DataSlot rawHighSlot;

    /** クライアント側(MenuType のファクトリ)。 */
    public FamiliarMenu(int windowId, Inventory inv) {
        this(windowId, inv, null);
    }

    /** サーバー側。data は持ち主の attachment そのもの。 */
    public FamiliarMenu(int windowId, Inventory inv, @Nullable FamiliarData data) {
        super(ModMenus.FAMILIAR_MENU, windowId);
        this.data = data;
        this.container = new SimpleContainer(SLOT_COUNT) {
            // スロットの中身が変わるたび attachment へ書き戻す(Slot#setChanged も container.setChanged() を呼ぶ)
            @Override
            public void setChanged() {
                super.setChanged();
                FamiliarMenu.this.saveToData();
            }
        };

        if (data != null) {
            // 読み込みでは書き戻しを起こさないよう、スロットを直接書き換える
            for (int i = 0; i < SLOT_COUNT; i++) {
                container.getItems().set(i, data.getItem(i));
            }
        }

        this.hintsSlot = addDataSlot(new MirrorSlot(data != null, () -> data.hintsEnabled() ? 1 : 0));
        this.rawLowSlot = addDataSlot(new MirrorSlot(data != null, () -> rawMask(data) & ((1 << RAW_LOW_BITS) - 1)));
        this.rawHighSlot = addDataSlot(new MirrorSlot(data != null, () -> rawMask(data) >>> RAW_LOW_BITS));

        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 9; j++) {
                this.addSlot(new FamiliarSlot(container, j + i * 9, 8 + j * 18, 18 + i * 18));
            }
        }
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 9; j++) {
                this.addSlot(new Slot(inv, j + i * 9 + 9, 8 + j * 18, 85 + i * 18));
            }
        }
        for (int k = 0; k < 9; k++) {
            this.addSlot(new Slot(inv, k, 8 + k * 18, 143));
        }
    }

    /** 持ち主にメニューを開く(サーバー)。 */
    public static void open(ServerPlayer player) {
        FamiliarData data = player.getAttachedOrCreate(ModAttachments.FAMILIAR_DATA);
        player.openMenu(new SimpleMenuProvider(
                (containerId, inventory, ignored) -> new FamiliarMenu(containerId, inventory, data),
                Component.translatable("container.medicalsystemcore.familiar")));
    }

    private static int rawMask(@Nullable FamiliarData data) {
        int mask = 0;
        if (data != null) {
            for (int i = 0; i < SLOT_COUNT; i++) {
                if (data.isRaw(i)) {
                    mask |= 1 << i;
                }
            }
        }
        return mask;
    }

    /** ヒントが ON か(クライアントでは DataSlot の同期値)。 */
    public boolean hintsEnabled() {
        return hintsSlot.get() != 0;
    }

    /** そのスロットが読めずに raw のまま保持されているか(操作不可)。 */
    public boolean isRawSlot(int index) {
        int mask = (rawHighSlot.get() << RAW_LOW_BITS) | rawLowSlot.get();
        return (mask >> index & 1) != 0;
    }

    /** 中身を持ち主の attachment へ書き戻す(サーバーのみ)。raw のスロットには触れない。 */
    private void saveToData() {
        if (data == null) {
            return;
        }
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (!data.isRaw(i)) {
                data.setItem(i, container.getItem(i));
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId) {
        if (buttonId == BUTTON_TOGGLE_HINTS && data != null) {
            data.setHintsEnabled(!data.hintsEnabled());
            return true;
        }
        return false;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        // shift クリック・スタック合流はスタックを直接書き換えて Slot#setChanged だけを呼ぶ経路があるため、閉じるときにも最終保存する
        saveToData();
    }

    @Override
    public boolean stillValid(Player player) {
        return player.isAlive() && player.getAttachedOrElse(ModAttachments.FAMILIAR_PRESENT, false);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot sourceSlot = slots.get(index);
        if (sourceSlot == null || !sourceSlot.hasItem() || !sourceSlot.mayPickup(player)) return ItemStack.EMPTY;
        ItemStack sourceStack = sourceSlot.getItem();
        ItemStack copyOfSourceStack = sourceStack.copy();

        final int playerInventoryStart = SLOT_COUNT;
        final int playerInventoryEnd = SLOT_COUNT + 27;
        final int playerHotbarEnd = playerInventoryEnd + 9;

        if (index < SLOT_COUNT) {
            // Familiar bag -> Player inventory
            if (!moveItemStackTo(sourceStack, playerInventoryStart, playerHotbarEnd, true)) {
                return ItemStack.EMPTY;
            }
        } else {
            // Player -> Familiar bag
            if (!moveItemStackTo(sourceStack, 0, SLOT_COUNT, false)) {
                // Fallback: player inventory <-> hotbar
                if (index < playerInventoryEnd) {
                    if (!moveItemStackTo(sourceStack, playerInventoryEnd, playerHotbarEnd, false)) {
                        return ItemStack.EMPTY;
                    }
                } else {
                    if (!moveItemStackTo(sourceStack, playerInventoryStart, playerInventoryEnd, false)) {
                        return ItemStack.EMPTY;
                    }
                }
            }
        }

        if (sourceStack.getCount() == 0) {
            sourceSlot.set(ItemStack.EMPTY);
        } else {
            sourceSlot.setChanged();
        }
        sourceSlot.onTake(player, sourceStack);
        return copyOfSourceStack;
    }

    /** 受け入れるのは医療バッグと同じ判定のアイテムから医師カードを除いたもの。raw のスロットは操作不可。 */
    private class FamiliarSlot extends Slot {
        FamiliarSlot(Container container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return !isRawSlot(getContainerSlot()) && MedicalBagMenu.canStoreInBag(stack) && !stack.is(ModItems.DOCTOR_CARD);
        }

        @Override
        public boolean mayPickup(Player player) {
            return !isRawSlot(getContainerSlot());
        }
    }

    /**
     * サーバーでは供給元の値を返し、クライアントでは同期された値を保持する DataSlot。
     * (サーバーは broadcastChanges で get() を見て変化を送り、クライアントは set() で受け取る)
     */
    private static final class MirrorSlot extends DataSlot {
        private final boolean serverSide;
        private final IntSupplier source;
        private int clientValue;

        MirrorSlot(boolean serverSide, IntSupplier source) {
            this.serverSide = serverSide;
            this.source = source;
        }

        @Override
        public int get() {
            return serverSide ? source.getAsInt() : clientValue;
        }

        @Override
        public void set(int value) {
            clientValue = value;
        }
    }
}
