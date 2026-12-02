package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 使い魔の保存データ(プレイヤーの attachment FAMILIAR_DATA)。27 スロットの収納とヒントの設定。
 *
 * <p>収納はスロットごとに独立して読む。読めないスロット(アイテムが存在しない・コンポーネントが壊れている等)は
 * エラーをログに出し、元のタグ(raw)のまま保持して、保存時にそのまま書き戻す。
 * 1 スロットが読めないだけで 27 スロット全体が空になり、次の保存で上書きされるのを避けるため。
 * raw のスロットは中身を持たず({@link #getItem} は EMPTY)、メニューからは操作できない({@link #isRaw})。</p>
 *
 * <p>保存形式は {@code slots: [{slot: int, item: <ItemStack>}, ...]}(空スロットは書かない)。
 * slot 番号が範囲外・重複で割り当てられないエントリも、そのまま書き戻す。</p>
 */
public final class FamiliarData {
    public static final int SLOT_COUNT = 27;

    private boolean hintsEnabled;
    private boolean welcomed;
    private boolean monitorTutorialShown;
    private final Slots slots;

    public FamiliarData() {
        this(true, false, false, new Slots());
    }

    private FamiliarData(boolean hintsEnabled, boolean welcomed, boolean monitorTutorialShown, Slots slots) {
        this.hintsEnabled = hintsEnabled;
        this.welcomed = welcomed;
        this.monitorTutorialShown = monitorTutorialShown;
        this.slots = slots;
    }

    public boolean hintsEnabled() {
        return hintsEnabled;
    }

    public void setHintsEnabled(boolean hintsEnabled) {
        this.hintsEnabled = hintsEnabled;
    }

    public boolean welcomed() {
        return welcomed;
    }

    public void setWelcomed(boolean welcomed) {
        this.welcomed = welcomed;
    }

    /** モニターの読み方の説明(READ_MONITOR)を送り済みか。 */
    public boolean monitorTutorialShown() {
        return monitorTutorialShown;
    }

    public void setMonitorTutorialShown(boolean monitorTutorialShown) {
        this.monitorTutorialShown = monitorTutorialShown;
    }

    /** そのスロットが読めずに raw のまま保持されているか。 */
    public boolean isRaw(int index) {
        return slots.raw[index] != null;
    }

    public ItemStack getItem(int index) {
        return slots.items.get(index);
    }

    /** スロットの中身を書き込む。raw のスロットには書き込めない(呼び出し側が isRaw を見て避ける)。 */
    public void setItem(int index, ItemStack stack) {
        if (slots.raw[index] != null) {
            throw new IllegalStateException("familiar slot " + index + " is held as raw data and cannot be overwritten");
        }
        slots.items.set(index, stack);
    }

    /** 保存用のスロット表現(items は読めたスロット、raw は読めなかったエントリのタグ、orphans は割り当て先の無いエントリ)。 */
    private static final class Slots {
        final NonNullList<ItemStack> items = NonNullList.withSize(SLOT_COUNT, ItemStack.EMPTY);
        final Tag[] raw = new Tag[SLOT_COUNT];
        final List<Tag> orphans = new ArrayList<>();

        <T> void readEntry(DynamicOps<T> ops, T entry) {
            DataResult<Entry> parsed = Entry.CODEC.parse(ops, entry);
            Optional<Entry> ok = parsed.result();
            if (ok.isPresent()) {
                int slot = ok.get().slot();
                if (isFree(slot)) {
                    items.set(slot, ok.get().item());
                    return;
                }
            }

            Tag rawTag = ops.convertTo(NbtOps.INSTANCE, entry);
            Integer slot = new Dynamic<>(ops, entry).get("slot").asNumber().result().map(Number::intValue).orElse(null);
            String reason = parsed.error().map(DataResult.Error::message).orElse("slot index out of range or duplicated");
            if (slot != null && isFree(slot)) {
                raw[slot] = rawTag;
                Medicalsystemcore.LOGGER.error("Familiar bag slot {} could not be read; keeping it as raw data (not editable): {}", slot, reason);
            } else {
                orphans.add(rawTag);
                Medicalsystemcore.LOGGER.error("Familiar bag has an entry that cannot be assigned to a slot; keeping it as raw data: {}", reason);
            }
        }

        private boolean isFree(int slot) {
            return slot >= 0 && slot < SLOT_COUNT && items.get(slot).isEmpty() && raw[slot] == null;
        }
    }

    private record Entry(int slot, ItemStack item) {
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("slot").forGetter(Entry::slot),
                ItemStack.CODEC.fieldOf("item").forGetter(Entry::item)
        ).apply(instance, Entry::new));
    }

    /** スロットごとに独立して読み書きする。リストでないなどスロットの区別すらつかない場合だけ全体のエラーにする。 */
    private static final Codec<Slots> SLOTS_CODEC = new Codec<>() {
        @Override
        public <T> DataResult<Pair<Slots, T>> decode(DynamicOps<T> ops, T input) {
            DataResult<Stream<T>> stream = ops.getStream(input);
            Optional<Stream<T>> entries = stream.result();
            if (entries.isEmpty()) {
                String message = stream.error().map(DataResult.Error::message).orElse("unknown");
                return DataResult.error(() -> "Familiar bag slots is not a list: " + message);
            }
            Slots slots = new Slots();
            entries.get().forEach(entry -> slots.readEntry(ops, entry));
            return DataResult.success(Pair.of(slots, ops.empty()));
        }

        @Override
        public <T> DataResult<T> encode(Slots slots, DynamicOps<T> ops, T prefix) {
            List<T> out = new ArrayList<>();
            for (int i = 0; i < SLOT_COUNT; i++) {
                if (slots.raw[i] != null) {
                    out.add(NbtOps.INSTANCE.convertTo(ops, slots.raw[i]));
                } else if (!slots.items.get(i).isEmpty()) {
                    DataResult<T> encoded = Entry.CODEC.encodeStart(ops, new Entry(i, slots.items.get(i)));
                    Optional<T> value = encoded.result();
                    if (value.isEmpty()) {
                        int slot = i;
                        String message = encoded.error().map(DataResult.Error::message).orElse("unknown");
                        return DataResult.error(() -> "Familiar bag slot " + slot + " could not be encoded: " + message);
                    }
                    out.add(value.get());
                }
            }
            for (Tag orphan : slots.orphans) {
                out.add(NbtOps.INSTANCE.convertTo(ops, orphan));
            }
            return ops.mergeToPrimitive(prefix, ops.createList(out.stream()));
        }
    };

    public static final Codec<FamiliarData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.BOOL.optionalFieldOf("hints_enabled", true).forGetter(FamiliarData::hintsEnabled),
            Codec.BOOL.optionalFieldOf("welcomed", false).forGetter(FamiliarData::welcomed),
            Codec.BOOL.optionalFieldOf("monitor_tutorial_shown", false).forGetter(FamiliarData::monitorTutorialShown),
            SLOTS_CODEC.optionalFieldOf("slots").forGetter(data -> Optional.of(data.slots))
    ).apply(instance, (hints, welcomed, monitorTutorialShown, slots) ->
            new FamiliarData(hints, welcomed, monitorTutorialShown, slots.orElseGet(Slots::new))));
}
