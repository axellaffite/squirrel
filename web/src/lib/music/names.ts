/** The server's playlist name limit, in characters once trimmed. */
export const PLAYLIST_NAME_MAX = 100;

export function playlistNameProblem(name: string): string | null {
	const length = [...name.trim()].length;
	if (length === 0) return 'Enter a name.';
	if (length > PLAYLIST_NAME_MAX) return `Names have at most ${PLAYLIST_NAME_MAX} characters.`;
	return null;
}
