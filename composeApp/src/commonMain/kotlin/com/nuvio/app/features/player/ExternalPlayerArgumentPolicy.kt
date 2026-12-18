package com.nuvio.app.features.player

/**
 * Decides whether values from add-ons or metadata can be passed to an external desktop player
 * as command-line arguments without one argument breaking into several.
 *
 * On Windows the JDK joins argv into ONE command line and quotes an argument only when it
 * contains a space or tab; it never escapes an embedded `"`, and a trailing `\` inside the quotes
 * it adds escapes the closing quote (CommandLineToArgvW rules). So a title, User-Agent, referrer
 * or origin containing `"` could inject extra options into mpv or VLC (for example a
 * `--script=` of the add-on's choosing). macOS and Linux pass argv through untouched.
 *
 * Header values cannot be altered without changing the request, so a stream carrying one is kept
 * in the built-in player ([acceptsHeaderValue], every OS: the gate runs before the OS is known in
 * shared code, and such values are never legitimate). The display title is ours to shape, so on
 * Windows it is neutralised ([displayTitle]). Every finished Windows command is checked once more
 * ([unsafeWindowsArgument]); a hit refuses the launch rather than run a split command.
 */
internal object ExternalPlayerArgumentPolicy {
    enum class Refusal { EmbeddedQuote, TrailingBackslash }

    fun refusalFor(value: String): Refusal? = when {
        '"' in value -> Refusal.EmbeddedQuote
        value.endsWith('\\') -> Refusal.TrailingBackslash
        else -> null
    }

    fun acceptsHeaderValue(value: String): Boolean = refusalFor(value) == null

    fun displayTitle(title: String, windows: Boolean): String {
        if (!windows) return title
        return title.replace('"', '\'').trimEnd('\\', ' ')
    }

    /** The first argument the Windows command line would split, or null when every argument is safe. */
    fun unsafeWindowsArgument(command: List<String>): Refusal? =
        command.asSequence().mapNotNull(::refusalFor).firstOrNull()
}
