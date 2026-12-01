/** Moving one playlist item, as the list shows it and as the API wants it (no I/O). */

export interface Move<T> {
	/** The list once moved. */
	list: T[];
	/** The item it now follows (`null`: to the top), for `PATCH …/items/{id}`. */
	after: T | null;
}

/** Moves the item at `from` so that it ends at index `to`; `null` when nothing moves. */
export function moveItem<T>(list: readonly T[], from: number, to: number): Move<T> | null {
	if (from < 0 || from >= list.length || to < 0 || to >= list.length || from === to) return null;
	const rest = list.filter((_, index) => index !== from);
	const moved = [...rest.slice(0, to), list[from], ...rest.slice(to)];
	return { list: moved, after: to === 0 ? null : moved[to - 1] };
}
