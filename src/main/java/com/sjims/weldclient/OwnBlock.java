package com.sjims.weldclient;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A mod's block with states and a shape of its own (format 20, Weld's step9l.md §3). The server sends its states in order and a shape
 * for each, so nothing is worked out twice; how it's placed, joined and held up is Weld's own code on the server ({@code own_states.rs},
 * {@code OwnBlock}), written again here so the game can show it at once.
 */
public class OwnBlock extends Block implements SimpleWaterloggedBlock {
	/** Where a block that faces who placed it looks; null for any other. */
	public static Direction front(BlockState state) {
		return state.getBlock() instanceof OwnBlock && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : null;
	}

	/** What the server sends about such a block. {@code faces} is "", "player", "all" or "axis"; a "" block is itself, or any whole top. */
	record Own(List<State> states, int usual, double[][][] shapes, int[] shape, boolean no_collision, boolean see_through, String faces,
		boolean walls, boolean two_high, boolean row, List<String> connects, List<String> stands, boolean asks_server) {
		private static final int MOST = 1024;

		/** What's wrong with it (a server isn't trusted); null when nothing is. */
		String problem() {
			if (states == null || shapes == null || shape == null || faces == null || connects == null || stands == null) {
				return "its states are incomplete";
			}
			long count = 1;
			Set<String> names = new HashSet<>();
			for (State s : states) {
				if (s == null || s.name() == null || s.values() == null || s.values().size() < 2 || s.values().contains(null) || !names.add(s.name())
					|| new HashSet<>(s.values()).size() != s.values().size() || !plain(s.name()) || !s.values().stream().allMatch(Own::plain)) {
					return "one of its states has no usable name or values";
				}
				count *= s.values().size();
				if (count > MOST) {
					return "it has more than " + MOST + " states";
				}
				if (!valueNames(s.property()).equals(s.values())) {
					return "its state " + s.name() + " isn't in this game's order";
				}
			}
			if (shape.length != count || usual < 0 || usual >= count) {
				return "it has " + count + " states and " + shape.length + " shapes";
			}
			for (int s : shape) {
				if (s < 0 || s >= shapes.length) {
					return "a shape is missing";
				}
			}
			for (double[][] boxes : shapes) {
				if (boxes == null || boxes.length > 256) {
					return "a shape has too many boxes";
				}
				for (double[] b : boxes) {
					if (b == null || b.length != 6 || !(b[0] < b[3] && b[1] < b[4] && b[2] < b[5]) || !(b[0] >= 0 && b[1] >= 0 && b[2] >= 0 && b[3] <= 16 && b[4] <= 24 && b[5] <= 16)) {
						return "a box of its shape isn't one";
					}
				}
			}
			for (String name : connects) {
				if (name == null || !name.isEmpty() && Identifier.tryParse(name.startsWith("#") ? name.substring(1) : name) == null) {
					return "it joins " + name + ", which isn't a name";
				}
			}
			for (String name : stands) {
				if (name == null || !name.isEmpty() && Identifier.tryParse(name.startsWith("#") ? name.substring(1) : name) == null) {
					return "it stands on " + name + ", which isn't a name";
				}
			}
			boolean facing = switch (faces) {
				case "" -> !walls && !row;
				case "player" -> has(BlockStateProperties.HORIZONTAL_FACING);
				case "all" -> !walls && !row && has(BlockStateProperties.FACING);
				case "axis" -> !walls && !row && has(BlockStateProperties.AXIS);
				default -> false;
			};
			boolean half = !two_high || has(BlockStateProperties.DOUBLE_BLOCK_HALF);
			boolean sides = connects.isEmpty() || has(BlockStateProperties.NORTH) && has(BlockStateProperties.EAST) && has(BlockStateProperties.SOUTH) && has(BlockStateProperties.WEST);
			boolean rows = !row || states.stream().anyMatch(s -> s.name().equals("row") && s.values().equals(ROW));
			return facing && half && sides && rows ? null : "what it does needs a state it hasn't got";
		}

		private boolean has(Property<?> property) {
			return states.stream().anyMatch(s -> s.name().equals(property.getName()) && s.property() == property);
		}

		private static boolean plain(String name) {
			return !name.isEmpty() && name.chars().allMatch(c -> c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_');
		}
	}

	private static final List<String> ROW = List.of("single", "left", "middle", "right");

	/** One property: its name, and its values in order. */
	record State(String name, List<String> values) {
		/** The game's own property where it has this one (it compares some by what they are, not by name), else one of these values. */
		Property<?> property() {
			for (Field f : BlockStateProperties.class.getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers()) && Property.class.isAssignableFrom(f.getType())) {
					try {
						Property<?> p = (Property<?>) f.get(null);
						if (p.getName().equals(name) && valueNames(p).equals(values)) {
							return p;
						}
					} catch (IllegalAccessException e) {
						throw new IllegalStateException(e);
					}
				}
			}
			if (values.equals(List.of("true", "false"))) {
				return BooleanProperty.create(name);
			}
			if (values.stream().allMatch(v -> v.length() <= 2 && v.chars().allMatch(Character::isDigit))) {
				int first = Integer.parseInt(values.getFirst());
				if (values.size() > 1 && Integer.parseInt(values.getLast()) == first + values.size() - 1) {
					return IntegerProperty.create(name, first, first + values.size() - 1);
				}
			}
			return new Words(name, values);
		}
	}

	private static <T extends Comparable<T>> List<String> valueNames(Property<T> p) {
		return p.getPossibleValues().stream().map(p::getName).toList();
	}

	/** A property whose values are a mod's words. */
	private static final class Words extends Property<String> {
		private final List<String> words;

		Words(String name, List<String> words) {
			super(name, String.class);
			this.words = List.copyOf(words);
		}

		@Override
		public List<String> getPossibleValues() {
			return words;
		}

		@Override
		public String getName(String value) {
			return value;
		}

		@Override
		public Optional<String> getValue(String name) {
			return words.contains(name) ? Optional.of(name) : Optional.empty();
		}

		@Override
		public int getInternalIndex(String value) {
			return words.indexOf(value);
		}

		@Override
		public boolean equals(Object other) {
			return this == other || other instanceof Words w && super.equals(other) && words.equals(w.words);
		}

		@Override
		public int generateHashCode() {
			return 31 * super.generateHashCode() + words.hashCode();
		}
	}

	/** The one being made: {@link Block}'s constructor asks for the states before this class has any field. */
	private static final ThreadLocal<Own> MAKING = new ThreadLocal<>();

	private final Own own;
	private final VoxelShape[] shapes;
	/** Each state's number; made when first asked for, which is after the constructor. */
	private Map<BlockState, Integer> numbers;

	private OwnBlock(Own own, BlockBehaviour.Properties properties) {
		super(properties);
		this.own = own;
		this.shapes = new VoxelShape[own.shapes().length];
		for (int i = 0; i < shapes.length; i++) {
			VoxelShape all = Shapes.empty();
			for (double[] b : own.shapes()[i]) {
				all = Shapes.or(all, Block.box(b[0], b[1], b[2], b[3], b[4], b[5]));
			}
			shapes[i] = all;
		}
		registerDefaultState(stateDefinition.getPossibleStates().get(own.usual()));
	}

	/** The block; {@code shows}: with a block entity for the items it shows. */
	static Block make(Own own, BlockBehaviour.Properties properties, boolean shows) {
		if (own.no_collision()) {
			properties.noCollision();
		}
		if (own.see_through()) {
			properties.noOcclusion().isSuffocating((state, level, pos) -> false).isRedstoneConductor((state, level, pos) -> false).isViewBlocking((state, level, pos, box) -> false);
		}
		MAKING.set(own);
		try {
			return shows ? new Showing(own, properties) : new OwnBlock(own, properties);
		} finally {
			MAKING.remove();
		}
	}

	/** One that shows items ({@link ShownItems}): in its lower half. */
	private static final class Showing extends OwnBlock implements EntityBlock {
		Showing(Own own, BlockBehaviour.Properties properties) {
			super(own, properties);
		}

		@Override
		public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
			return isUpper(state) ? null : new ShownItems.Entity(pos, state);
		}
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		for (State s : MAKING.get().states()) {
			builder.add(s.property());
		}
	}

	private synchronized VoxelShape shape(BlockState state) {
		if (numbers == null) {
			Map<BlockState, Integer> all = new IdentityHashMap<>();
			for (BlockState s : stateDefinition.getPossibleStates()) {
				all.put(s, all.size());
			}
			numbers = all;
		}
		return shapes[own.shape()[numbers.get(state)]];
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return shape(state);
	}

	@Override
	protected boolean propagatesSkylightDown(BlockState state) {
		return (own.see_through() || !isShapeFullBlock(shape(state))) && state.getFluidState().isEmpty();
	}

	private static boolean wet(BlockState state) {
		return state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED);
	}

	@Override
	protected FluidState getFluidState(BlockState state) {
		return wet(state) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
	}

	@Override
	public boolean canPlaceLiquid(LivingEntity by, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
		return state.hasProperty(BlockStateProperties.WATERLOGGED) && SimpleWaterloggedBlock.super.canPlaceLiquid(by, level, pos, state, fluid);
	}

	@Override
	public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
		return state.hasProperty(BlockStateProperties.WATERLOGGED) && SimpleWaterloggedBlock.super.placeLiquid(level, pos, state, fluid);
	}

	@Override
	public ItemStack pickupBlock(LivingEntity by, LevelAccessor level, BlockPos pos, BlockState state) {
		return state.hasProperty(BlockStateProperties.WATERLOGGED) ? SimpleWaterloggedBlock.super.pickupBlock(by, level, pos, state) : ItemStack.EMPTY;
	}

	private static boolean isUpper(BlockState state) {
		return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
	}

	/** Whether {@code state} is one of the blocks and tags named; "" is the caller's to know. */
	private static boolean named(List<String> names, BlockState state) {
		for (String name : names) {
			if (name.isEmpty()) {
				continue;
			}
			if (name.startsWith("#") ? state.is(TagKey.create(Registries.BLOCK, Identifier.parse(name.substring(1)))) : BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(Identifier.parse(name))) {
				return true;
			}
		}
		return false;
	}

	private boolean joins(BlockState other) {
		return own.connects().contains("") && other.is(this) || named(own.connects(), other);
	}

	/** The state with its joints and its place in a row; {@code side}: one already looked at. */
	private BlockState joined(BlockState state, BlockGetter level, BlockPos pos, Direction side, BlockState there) {
		java.util.function.Function<Direction, BlockState> beside = d -> d == side ? there : level.getBlockState(pos.relative(d));
		if (!own.connects().isEmpty()) {
			state = state.setValue(BlockStateProperties.NORTH, joins(beside.apply(Direction.NORTH))).setValue(BlockStateProperties.EAST, joins(beside.apply(Direction.EAST)))
				.setValue(BlockStateProperties.SOUTH, joins(beside.apply(Direction.SOUTH))).setValue(BlockStateProperties.WEST, joins(beside.apply(Direction.WEST)));
		}
		if (own.row()) {
			Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
			boolean left = inRow(beside.apply(facing.getClockWise()), facing);
			boolean right = inRow(beside.apply(facing.getCounterClockWise()), facing);
			state = with(state, "row", left ? right ? "middle" : "right" : right ? "left" : "single");
		}
		return state;
	}

	private boolean inRow(BlockState other, Direction facing) {
		return other.is(this) && other.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing;
	}

	private BlockState with(BlockState state, String name, String value) {
		return set(state, stateDefinition.getProperty(name), value);
	}

	private static <T extends Comparable<T>> BlockState set(BlockState state, Property<T> property, String value) {
		return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		// A rule of the mod's own is the server's to ask.
		if (own.asks_server()) {
			return null;
		}
		Level level = context.getLevel();
		BlockPos pos = context.getClickedPos();
		if (own.two_high() && (pos.getY() >= level.getMaxY() || !level.getBlockState(pos.above()).canBeReplaced(context))) {
			return null;
		}
		BlockState state = defaultBlockState();
		if (state.hasProperty(BlockStateProperties.WATERLOGGED)) {
			state = state.setValue(BlockStateProperties.WATERLOGGED, level.getFluidState(pos).isSourceOfType(Fluids.WATER));
		}
		if (own.walls()) {
			for (Direction d : context.getNearestLookingDirections()) {
				if (d.getAxis().isHorizontal()) {
					BlockState there = state.setValue(BlockStateProperties.HORIZONTAL_FACING, d.getOpposite());
					if (canSurvive(there, level, pos)) {
						return joined(there, level, pos, null, null);
					}
				}
			}
			return null;
		}
		state = switch (own.faces()) {
			case "player" -> state.setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection().getOpposite());
			case "all" -> state.setValue(BlockStateProperties.FACING, context.getNearestLookingDirection().getOpposite());
			case "axis" -> state.setValue(BlockStateProperties.AXIS, context.getClickedFace().getAxis());
			default -> state;
		};
		return joined(state, level, pos, null, null);
	}

	@Override
	protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos, Direction side, BlockPos neighbour, BlockState there, RandomSource random) {
		if (wet(state)) {
			ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
		}
		if (side.getAxis().isHorizontal()) {
			if (own.walls() && !canSurvive(state, level, pos)) {
				return Blocks.AIR.defaultBlockState();
			}
			return joined(state, level, pos, side, there);
		}
		if (own.two_high() && isUpper(state) == (side == Direction.DOWN)) {
			if (!there.is(this) || isUpper(there) == isUpper(state)) {
				return Blocks.AIR.defaultBlockState();
			}
			BlockState same = there.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF));
			if (state.hasProperty(BlockStateProperties.WATERLOGGED)) {
				same = same.setValue(BlockStateProperties.WATERLOGGED, wet(state));
			}
			return joined(same, level, pos, null, null);
		}
		return side == Direction.DOWN && !canSurvive(state, level, pos) ? Blocks.AIR.defaultBlockState() : state;
	}

	@Override
	protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
		BlockPos below = pos.below();
		BlockState under = level.getBlockState(below);
		if (own.two_high() && isUpper(state)) {
			return under.is(this) && !isUpper(under);
		}
		if (own.walls()) {
			Direction front = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
			BlockPos wall = pos.relative(front.getOpposite());
			if (!level.getBlockState(wall).isFaceSturdy(level, wall, front)) {
				return false;
			}
		}
		return own.stands().isEmpty() || own.stands().contains("") && under.isFaceSturdy(level, below, Direction.UP) || named(own.stands(), under);
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack item) {
		if (own.two_high()) {
			BlockPos above = pos.above();
			BlockState upper = state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
			if (state.hasProperty(BlockStateProperties.WATERLOGGED)) {
				upper = upper.setValue(BlockStateProperties.WATERLOGGED, level.getFluidState(above).isSourceOfType(Fluids.WATER));
			}
			level.setBlock(above, joined(upper, level, above, null, null), Block.UPDATE_ALL);
		}
	}
}
