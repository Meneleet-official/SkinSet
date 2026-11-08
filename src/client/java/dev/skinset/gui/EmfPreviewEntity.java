package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import traben.entity_model_features.utils.EMFEntity;
import traben.entity_texture_features.features.state.HoldsETFRenderState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A stand-in for the player that Entity Model Features / Entity Texture Features read their animation inputs from
 * (head angles come from the render state, but sneaking, position, ground contact and age come from the entity).
 * The preview draws a hand-made render state that has no entity, so without this those mods see nothing and resource
 * packs such as Fresh Animations' player extension get no head turn, no jump and no crouch. Only touched when EMF is
 * loaded ({@link #attach}); never reference this class otherwise.
 */
final class EmfPreviewEntity implements EMFEntity {
	private final UUID uuid = UUID.randomUUID();
	private final Map<String, Float> variables = new HashMap<>();
	private double x;
	private double y;
	private double prevY;
	private float age;
	private float yaw;
	private boolean sneaking;
	private boolean onGround = true;
	private Vec3 velocity = Vec3.ZERO;

	/** Makes {@code state} readable by EMF/ETF, backed by a new stand-in entity, and returns that entity. */
	static EmfPreviewEntity attach(EntityRenderState state) {
		EmfPreviewEntity entity = new EmfPreviewEntity();
		((HoldsETFRenderState) state).etf$initState(entity);
		return entity;
	}

	/** Once per frame, before the figure is drawn. {@code lift} is the height above the ground in blocks. */
	void update(float ageInTicks, float yaw, boolean sneaking, double lift) {
		this.age = ageInTicks;
		this.yaw = yaw;
		this.sneaking = sneaking;
		this.prevY = y;
		this.y = lift;
		this.onGround = lift <= 0.0001;
		// Height and "in the air" are enough for the jump pose. Packs also drive the cape from the speed, and a falling
		// player's cape flies up over the head: the menu figure has no wind, so it reports standing still.
		this.velocity = Vec3.ZERO;
	}

	@Override
	public double emf$prevX() {
		return x;
	}

	@Override
	public double emf$getX() {
		return x;
	}

	@Override
	public double emf$prevY() {
		return prevY;
	}

	@Override
	public double emf$getY() {
		return y;
	}

	@Override
	public double emf$prevZ() {
		return 0;
	}

	@Override
	public double emf$getZ() {
		return 0;
	}

	@Override
	public float emf$prevPitch() {
		return 0;
	}

	@Override
	public float emf$getPitch() {
		return 0;
	}

	@Override
	public boolean emf$isTouchingWater() {
		return false;
	}

	@Override
	public boolean emf$isOnFire() {
		return false;
	}

	@Override
	public boolean emf$hasVehicle() {
		return false;
	}

	@Override
	public boolean emf$isOnGround() {
		return onGround;
	}

	@Override
	public boolean emf$isAlive() {
		return true;
	}

	@Override
	public boolean emf$isGlowing() {
		return false;
	}

	@Override
	public boolean emf$isInLava() {
		return false;
	}

	@Override
	public boolean emf$isInvisible() {
		return false;
	}

	@Override
	public boolean emf$hasPassengers() {
		return false;
	}

	@Override
	public boolean emf$isSneaking() {
		return sneaking;
	}

	@Override
	public boolean emf$isSprinting() {
		return false;
	}

	@Override
	public boolean emf$isWet() {
		return false;
	}

	@Override
	public float emf$age() {
		return age;
	}

	@Override
	public float emf$getYaw() {
		return yaw;
	}

	@Override
	public Vec3 emf$getVelocity() {
		return velocity;
	}

	@Override
	public String emf$getTypeString() {
		return "player";
	}

	@Override
	public Map<String, Float> emf$getVariableMap() {
		return variables;
	}

	@Override
	public boolean etf$canBeBright() {
		return true;
	}

	@Override
	public boolean etf$isBlockEntity() {
		return false;
	}

	@Override
	public EntityType<?> etf$getType() {
		return EntityTypes.PLAYER;
	}

	@Override
	public UUID etf$getUuid() {
		return uuid;
	}

	@Override
	public Level etf$getWorld() {
		return Minecraft.getInstance().level;
	}

	@Override
	public BlockPos etf$getBlockPos() {
		return BlockPos.ZERO;
	}

	@Override
	public int etf$getOptifineId() {
		return uuid.hashCode();
	}

	@Override
	public int etf$getOptifineVehicleId() {
		return 0;
	}

	@Override
	public int etf$getBlockY() {
		return (int) Math.floor(y);
	}

	/** Never empty: Entity Texture Features logs an error on every frame for an entity whose data it reads as empty. */
	@Override
	public CompoundTag etf$getNbt() {
		CompoundTag tag = new CompoundTag();
		tag.putString("id", "minecraft:player");
		return tag;
	}

	@Override
	public boolean etf$hasCustomName() {
		return false;
	}

	@Override
	public Component etf$getCustomName() {
		return null;
	}

	@Override
	public Team etf$getScoreboardTeam() {
		return null;
	}

	@Override
	public Iterable<ItemStack> etf$getItemsEquipped() {
		return List.of();
	}

	@Override
	public Iterable<ItemStack> etf$getHandItems() {
		return List.of();
	}

	@Override
	public Iterable<ItemStack> etf$getArmorItems() {
		return List.of();
	}

	@Override
	public float etf$distanceTo(Entity other) {
		return 0;
	}

	@Override
	public Vec3 etf$getVelocity() {
		return velocity;
	}

	@Override
	public Pose etf$getPose() {
		return sneaking ? Pose.CROUCHING : Pose.STANDING;
	}

	@Override
	public String etf$getEntityKey() {
		return uuid.toString();
	}
}
