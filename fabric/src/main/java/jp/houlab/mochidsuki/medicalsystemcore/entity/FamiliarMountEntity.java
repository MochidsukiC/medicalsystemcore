package jp.houlab.mochidsuki.medicalsystemcore.entity;

import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * 使い魔に乗るための乗り物。持ち主 1 人だけが乗り、見た目は使い魔のモデル(クライアントのレンダラー)。
 *
 * <p>乗り心地は HappyGhast の騎乗と同じ(ハーネス無し)。HappyGhast の騎乗は LivingEntity#aiStep の travelRidden が
 * getRiddenInput・tickRidden・travel を呼ぶ形なので、LivingEntity を直接継承し、HappyGhast のそれらの実装をそのまま写している
 * (Mob を継承しないのでリード・AI・鳴き声・despawn は無い)。HappyGhast と違うのは、ハーネスが不要なこと・持ち主 1 人だけが乗れること・
 * 速度(FLYING_SPEED)の 3 点だけ。</p>
 *
 * <p>ディスクには保存しない({@link #saveAsPassenger}・{@link #shouldBeSaved})。EntityType#noSave は
 * サーバーの Entity#startRiding が「保存できないエンティティには乗れない」として拒否するので使えない。</p>
 */
public class FamiliarMountEntity extends LivingEntity {
    /**
     * 飛行速度の属性値。HappyGhast は 0.05。travelFlying の水平の定常移動量は 6.5 · f² / 0.09 ブロック/tick
     * (毎 tick の加速 = 入力 3.9f × speed f·5/3、毎 tick 0.91 倍)なので、全速前進でダッシュ相当の約 5.6 ブロック/秒(0.28 ブロック/tick)になる f。
     * 入力の倍率・慣性は HappyGhast のまま、この値だけで速度を決める。
     */
    private static final float FLYING_SPEED = 0.0623F;

    /** 持ち主の UUID(サーバーのみ。ディスクにも同期にも載せない。クライアントは乗っているプレイヤーから判断する)。 */
    private @Nullable UUID ownerUuid;
    /** 最初の tick が済んだか。生成と同じ tick に乗せるので、乗客無しの判定は 2 回目の tick から行う。 */
    private boolean firstTickDone;

    public FamiliarMountEntity(EntityType<? extends FamiliarMountEntity> type, Level level) {
        super(type, level);
        this.setInvulnerable(true);
        this.setSilent(true);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return LivingEntity.createLivingAttributes().add(Attributes.FLYING_SPEED, FLYING_SPEED);
    }

    public void setOwnerUuid(@Nullable UUID ownerUuid) {
        this.ownerUuid = ownerUuid;
    }

    // ========== 寿命 ==========

    @Override
    public void tick() {
        super.tick();
        if (this.level() instanceof ServerLevel) {
            if (this.shouldDiscard()) {
                this.discard();
            }
            this.firstTickDone = true;
        }
    }

    private boolean shouldDiscard() {
        if (!this.isVehicle()) {
            return this.firstTickDone;
        }
        if (this.ownerUuid == null || !(this.getControllingPassenger() instanceof ServerPlayer rider) || !rider.getUUID().equals(this.ownerUuid)) {
            return true;
        }
        // 持ち主 = 操縦者。死亡・使い魔が出ていない状態(医師カードを失った等)なら降ろして消す
        return !rider.isAlive() || !FamiliarManager.isPresent(rider);
    }

    /** 持ち主 1 人だけが乗れる。クライアントは force で乗せられるので、この判定(ownerUuid はサーバーだけ)を通らない。 */
    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return super.canAddPassenger(passenger) && this.ownerUuid != null && passenger.getUUID().equals(this.ownerUuid);
    }

    // ========== 保存しない ==========

    /** プレイヤーの RootVehicle もチャンクの保存も、id を書く saveAsPassenger を通る。false を返せば何も書かれない。 */
    @Override
    public boolean saveAsPassenger(ValueOutput output) {
        return false;
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    /**
     * 持ち主の UUID の読み書き。ディスクには届かない(saveAsPassenger が false)が、別ディメンションへの移動は
     * saveWithoutId → load でメモリ上に作り直されるので、そこで持ち主を失わないために必要。
     */
    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        this.ownerUuid = input.read("Owner", UUIDUtil.CODEC).orElse(null);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        if (this.ownerUuid != null) {
            output.store("Owner", UUIDUtil.CODEC, this.ownerUuid);
        }
    }

    // ========== 乗り心地(HappyGhast と同じ) ==========

    @Override
    public @Nullable LivingEntity getControllingPassenger() {
        return this.getFirstPassenger() instanceof Player player ? player : null;
    }

    @Override
    protected Vec3 getRiddenInput(Player controller, Vec3 selfInput) {
        float strafe = controller.xxa;
        float forward = 0.0F;
        float up = 0.0F;
        if (controller.zza != 0.0F) {
            float forwardLook = Mth.cos(controller.getXRot() * (float) (Math.PI / 180.0));
            float upLook = -Mth.sin(controller.getXRot() * (float) (Math.PI / 180.0));
            if (controller.zza < 0.0F) {
                forwardLook *= -0.5F;
                upLook *= -0.5F;
            }

            up = upLook;
            forward = forwardLook;
        }

        if (controller.isJumping()) {
            up += 0.5F;
        }

        return new Vec3(strafe, up, forward).scale(3.9F * this.getAttributeValue(Attributes.FLYING_SPEED));
    }

    protected Vec2 getRiddenRotation(LivingEntity controller) {
        return new Vec2(controller.getXRot() * 0.5F, controller.getYRot());
    }

    @Override
    protected void tickRidden(Player controller, Vec3 riddenInput) {
        super.tickRidden(controller, riddenInput);
        Vec2 rotation = this.getRiddenRotation(controller);
        float yRot = this.getYRot();
        float diff = Mth.wrapDegrees(rotation.y - yRot);
        yRot += diff * 0.08F;
        this.setRot(yRot, rotation.x);
        this.yRotO = this.yBodyRot = this.yHeadRot = yRot;
    }

    @Override
    public void travel(Vec3 input) {
        float speed = (float) this.getAttributeValue(Attributes.FLYING_SPEED) * 5.0F / 3.0F;
        this.travelFlying(input, speed, speed, speed);
    }

    @Override
    protected void checkFallDamage(double ya, boolean onGround, BlockState onState, BlockPos pos) {
    }

    @Override
    public boolean onClimbable() {
        return false;
    }

    /** サーバーの「浮遊しすぎ」の判定(clientVehicleIsFloating)を免除する。HappyGhast と同じ。 */
    @Override
    public boolean isFlyingVehicle() {
        return true;
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        return new Vec3(this.getX(), this.getBoundingBox().maxY, this.getZ());
    }

    // ========== 性質 ==========

    @Override
    public HumanoidArm getMainArm() {
        return HumanoidArm.RIGHT;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean canBeCollidedWith(@Nullable Entity other) {
        return false;
    }

    @Override
    protected boolean shouldDropLoot(ServerLevel level) {
        return false;
    }

    @Override
    public boolean shouldDropExperience() {
        return false;
    }
}
