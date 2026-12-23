package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.List;

/** A mod screen's shift-click routes as slot ranges, as the server makes them (Weld's menus.rs, bug M6). */
final class ShiftClicks {
	/** From a slot in {@code [from, fromEnd)} into the first target that takes anything. */
	record Moves(int from, int fromEnd, List<int[]> targets, boolean backward) {}

	private ShiftClicks() {}

	/**
	 * The layout's shift-click routes as slot ranges, as the server makes them: a slot or a
	 * group by its place; "player"
	 * as a source is the inventory and the hotbar (each with its own route under the fallback, which adds the
	 * other half after the route's targets), as a target its 36 slots as one range, as vanilla's chest and
	 * furnace (backward: the hotbar first, from the right).
	 */
	static List<Moves> of(ContentList.Menu layout) {
		int n = layout.slots().size();
		int[] main = {n, n + 27};
		int[] hotbar = {n + 27, n + 36};
		List<Moves> out = new ArrayList<>();
		ContentList.Route fromPlayer = null;
		for (ContentList.Route r : layout.routes()) {
			List<int[]> targets = new ArrayList<>();
			for (String t : r.to()) {
				if (t.equals(ContentList.PLAYER)) {
					targets.add(new int[] {n, n + 36});
				} else {
					targets.add(range(layout, t));
				}
			}
			boolean backward = r.fill().equals("backward");
			if (r.from().equals(ContentList.PLAYER)) {
				fromPlayer = r;
				if (layout.fallback()) {
					List<int[]> fromMain = new ArrayList<>(targets);
					fromMain.add(hotbar);
					List<int[]> fromHotbar = new ArrayList<>(targets);
					fromHotbar.add(main);
					out.add(new Moves(main[0], main[1], fromMain, backward));
					out.add(new Moves(hotbar[0], hotbar[1], fromHotbar, backward));
				} else {
					out.add(new Moves(main[0], hotbar[1], targets, backward));
				}
			} else {
				int[] from = range(layout, r.from());
				out.add(new Moves(from[0], from[1], targets, backward));
			}
		}
		if (layout.fallback() && fromPlayer == null) {
			out.add(new Moves(main[0], main[1], List.of(hotbar), false));
			out.add(new Moves(hotbar[0], hotbar[1], List.of(main), false));
		}
		return out;
	}

	/** A group's slots, or the one slot of that name. */
	private static int[] range(ContentList.Menu layout, String name) {
		for (ContentList.Group g : layout.groups()) {
			if (g.name().equals(name)) {
				return new int[] {g.first(), g.first() + g.count()};
			}
		}
		for (int i = 0; i < layout.slots().size(); i++) {
			if (layout.slots().get(i).name().equals(name)) {
				return new int[] {i, i + 1};
			}
		}
		throw new IllegalArgumentException("no slot " + name);
	}
}
