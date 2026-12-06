package com.qalsmartkeyboard.ime.vault

/** Whether the password vault can serve the keyboard right now (ADR 0051). */
enum class VaultState {
    /** Nobody is signed in and this phone holds no vault: there is nothing to unlock. */
    NO_VAULT,

    /** A vault exists but is locked: the panel offers Unlock, which opens Zekey's own unlock screen. */
    LOCKED,

    /**
     * The phone itself is locked (a field over the lock screen): nothing is listed or released, even if the vault is still
     * open, until the person unlocks the phone (V2 L2).
     */
    DEVICE_LOCKED,

    UNLOCKED,
}

/** Who the focused field belongs to, as far as the vault is concerned. */
enum class VaultRequester {
    /** An ordinary app: logins linked to its package and signing certificate are offered first. */
    APP,

    /**
     * A browser: the keyboard is not told which site is open (EditorInfo carries no address), so nothing is offered
     * automatically; the person searches and is reminded to check the address bar (R2 D10).
     */
    BROWSER,

    /** Zekey itself: its own screens (the master password among them) are never filled from the vault. */
    OWN_APP,
}

/**
 * The app the focused field belongs to, as the panel names it before anything is filled (V2 H1): its label, its package
 * and whether Google Play installed it. The same lines "Search Zekey" shows; a look-alike app is told apart by them.
 */
data class RequesterIdentity(val label: String, val packageName: String, val fromPlayStore: Boolean)

/** Which value a tap releases. */
enum class FieldRole {
    /** The login (username, else e-mail), into a field that is not a password field. */
    USERNAME,

    /** The password, only into a password field. */
    PASSWORD,
}

/**
 * One login as the keyboard may show it: the vault entry's id, its name and a masked login ([LoginMask]). It never holds
 * a password, and the full login reaches the keyboard only through [VaultFillPort.release] at the moment of a tap.
 */
data class VaultLabel(
    val id: String,
    val title: String,
    val maskedLogin: String,
    val hasLogin: Boolean,
    val hasPassword: Boolean,
) {
    override fun toString() = "VaultLabel(redacted)"
}

/**
 * The password vault as the keyboard sees it (ADR 0051). `:ime` is network-free and knows nothing about the vault's
 * storage or cryptography (`NoNetworkTest`), so it only defines this port; `:app` implements it over the process-shared
 * vault repository and injects it through [VaultFillPortHolder], like [com.qalsmartkeyboard.ime.theme.ThemeAccessHolder].
 *
 * Every method but [requestUnlock], [addListener] and [finished] may decrypt or read files: call them off the main
 * thread. Nothing here returns a password except [release], which the implementation answers only while the vault is
 * unlocked at that moment; the keyboard commits what it returns at once and overwrites the array.
 */
interface VaultFillPort {
    fun state(): VaultState

    fun requester(packageName: String): VaultRequester

    /** How the panel names [packageName] (label, package, installed by Play or not). */
    fun identity(packageName: String): RequesterIdentity

    /** The logins linked to [packageName] (package and signing certificate), newest first; none for a browser. */
    fun matches(packageName: String): List<VaultLabel>

    /**
     * Every login whose name, login or site contains [query] (all of them for a blank query), by name. The panel lists
     * them only when the person searched or chose "Show all logins" (V2 H1).
     */
    fun search(query: String): List<VaultLabel>

    /**
     * The value of [entryId] for [role], or null (locked, phone locked, gone, not a login, no such value, Zekey's own
     * package). A **password** of a login that is not linked to [packageName] (every login, in a browser) is released only
     * when [unlinkedConfirmed]: the person confirmed a second time, on a line that named the app (V2 H1). The caller owns
     * the array: it overwrites it after the commit.
     */
    fun release(entryId: String, packageName: String, role: FieldRole, unlinkedConfirmed: Boolean): CharArray?

    /**
     * Opens Zekey's unlock screen above the typing app (the keyboard hides meanwhile). [onDone] runs once, on the main
     * thread, with true when the vault was unlocked; false when it was cancelled or the screen could not open.
     */
    fun requestUnlock(onDone: (Boolean) -> Unit)

    /** [listener] runs on any thread when the vault locks or unlocks. Close the handle to remove it. */
    fun addListener(listener: () -> Unit): AutoCloseable

    /**
     * The panel is done with the vault (closed, or a password was filled): a short grace window the unlock opened for
     * the keyboard (auto-lock "Immediately") ends now.
     */
    fun finished()
}

/**
 * Process-wide injection point. The system instantiates the keyboard service, so the app registers a factory in
 * `Application.onCreate`; the service calls [create] off the main thread. Without a factory the panel can only open the
 * app.
 */
object VaultFillPortHolder {
    @Volatile var factory: (() -> VaultFillPort?)? = null

    @Volatile private var instance: VaultFillPort? = null

    fun create(): VaultFillPort? = instance ?: synchronized(this) {
        instance ?: factory?.invoke()?.also { instance = it }
    }

    internal fun resetForTest() {
        factory = null
        instance = null
    }
}

/**
 * How a login is shown in the keyboard: enough to tell two accounts apart, not enough to read it off a shoulder.
 * `alice@example.com` → `al•••@example.com`; `alice_w` → `al•••_w`; anything of four characters or fewer → `•••`.
 */
object LoginMask {
    private const val DOTS = "•••"

    fun mask(login: String): String {
        val l = login.trim()
        if (l.isEmpty()) return ""
        val at = l.lastIndexOf('@')
        if (at > 0) {
            val local = l.substring(0, at)
            val head = if (local.length > 2) local.take(2) else ""
            return head + DOTS + l.substring(at)
        }
        if (l.length <= 4) return DOTS
        return l.take(2) + DOTS + l.takeLast(2)
    }
}
