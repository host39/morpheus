package com.host39.morpheus

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.client.Encryption
import com.host39.morpheus.client.NewWays
import com.host39.morpheus.client.Secret
import com.host39.morpheus.client.Status
import com.host39.morpheus.client.WayKind
import com.host39.morpheus.client.createRecoveryKey
import com.host39.morpheus.client.greet
import com.host39.morpheus.client.signIn
import com.host39.morpheus.client.synchronize
import com.host39.morpheus.client.unlock
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Review
import com.host39.morpheus.night.Tag
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.storage.Library
import com.host39.morpheus.sync.Account
import com.host39.morpheus.sync.DeviceStore
import com.host39.morpheus.sync.HttpServer
import com.host39.morpheus.sync.PhoneStorage
import com.host39.morpheus.sync.SignUp
import com.host39.morpheus.sync.VaultMemoryStore
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `make server` on the computer that runs the emulator, with the settings of `make setup`. After
 * `adb reverse tcp:3000 tcp:3000` it has the same address on the phone.
 */
private const val SERVER = "http://localhost:3000"
private const val SETUP_TOKEN = "local-setup-token-change-me"
private const val PASSWORD = "correct horse battery"
private const val PASSPHRASE = "seven quiet foxes sleep"
private const val WAIT_MS = 20_000L
/** The phone decides when it uploads on its own. */
private const val UPLOAD_MS = 90_000L

/** Syncs the app with a real server. Every test has accounts and data of its own. */
@RunWith(AndroidJUnit4::class)
class SyncTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val libraries = Phone.app.libraries
    private val sync = Phone.app.sync
    private val before = libraries.current.value
    private val library = libraries.create()
    private val alarm =
        Alarm(time = LocalTime.of(7, 0), days = setOf(DayOfWeek.MONDAY), label = "Work")

    @Before
    fun startClean() {
        Phone.setDarkTheme(true)
        Phone.allowNotifications()
        Phone.unlock()
        libraries.select(library)
    }

    @After
    fun goBack() {
        sync.signOut()
        libraries.select(before)
    }

    @Test
    fun keepsTwoPhonesTheSame() {
        val username = createUsername()
        val id = library.nights.addSampleNight(daysAgo = 2)
        library.nights.addSampleNight(daysAgo = 1)
        library.alarms.save(alarm)
        library.settings.save(Preferences(goalMinutes = 450))
        val other = OtherPhone()

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Start Sleep")
            openSettings()
            waitFor("Connect To A Server")
            takeScreenshot("settings-without-server")
            press("Connect To A Server")
            fill("Server Address", SERVER)
            press("Continue")
            waitFor("Username")
            if (isShown("Setup Token")) fill("Setup Token", SETUP_TOKEN)
            else press("Create Account")
            fill("Username", username)
            fill("Password", PASSWORD)
            takeScreenshot("sign-in")
            press("Create And Sign In")
            waitFor("Signed In As")
            waitFor("Nothing")
            takeScreenshot("settings-synced")

            // A new phone gets everything, but its alarms wait for the user.
            other.signIn(username)
            assertEquals(0, other.sync().waiting.toInt())
            assertEquals(library.nights.listNights(), other.library.nights.listNights())
            for (night in library.nights.listNights()) {
                val recording = library.nights.readRecording(night)
                assertEquals(recording, other.library.nights.readRecording(night))
            }
            assertEquals(450, other.library.settings.preferences.value.goalMinutes)
            val restored = other.library.alarms.state.value.alarms.single()
            assertEquals(alarm.copy(enabled = false), restored.alarm)
            assertTrue(restored.arrived)

            // Both change the same night. The app uploads on its own and shows what it finds.
            other.library.nights.saveReview(id, Review(rating = 2))
            other.sync()
            library.nights.saveReview(id, Review(rating = 5, tags = setOf(Tag.WORKOUT)))
            waitFor("Changed In Two Places", UPLOAD_MS)
            compose.onNodeWithText("Keep This Phone's").performScrollTo()
            takeScreenshot("settings-conflict")
            press("Keep This Phone's")
            compose.waitUntil(UPLOAD_MS) {
                other.sync()
                val review = other.library.nights.listNights().single { it.id == id }.review
                review.rating == 5
            }
            assertFalse(isShown("Changed In Two Places"))

            // An alarm that is new here does not ring before the user wants it to.
            other.library.alarms.save(alarm.copy(id = UUID.randomUUID().toString()))
            other.sync()
            press("Sync Now")
            waitFor("1 Alarm Restored")
            compose.onNodeWithText("Review Alarms").performScrollTo()
            takeScreenshot("settings-restored")
            press("Review Alarms")
            waitFor("From Another Phone")
            takeScreenshot("alarms-restored")
        }
    }

    @Test
    fun changesWhoCanOpenAnAccount() {
        val username = createUsername()
        library.nights.addSampleNight(daysAgo = 2)
        assertNull(create(username))
        val other = OtherPhone()
        other.signIn(username)
        assertEquals(Encryption.SERVER, other.sync().encryption)

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Start Sleep")
            openSettings()
            press("Who Can Open My Data")
            waitFor("Before You Choose Only My Devices")
            takeScreenshot("encryption-server")
            press("Only My Devices")
            compose
                .onNodeWithContentDescription("I Stored The Recovery Key")
                .performScrollTo()
                .performClick()
            takeScreenshot("encryption-set-up")
            fill("Your Password", PASSWORD)
            press("Use Only My Devices")
            waitFor("Ways To Unlock")
            waitFor("Recovery Key")
            press("Add A Way To Unlock")
            press("Passphrase")
            compose
                .onNode(hasText("Passphrase") and hasSetTextAction())
                .performScrollTo()
                .performTextInput(PASSPHRASE)
            press("Add")
            compose.waitUntil(WAIT_MS) {
                sync.listWays().any { it.kind == WayKind.PASSPHRASE } && !isShown("One Moment")
            }
            takeScreenshot("encryption-only-my-devices")
        }

        // The key is only here so far, and a phone without it sends nothing.
        library.nights.addSampleNight(daysAgo = 1)
        assertTrue(sync.synchronize())
        assertEquals(0, sync.state.value.status?.waiting?.toInt())
        assertEquals(Encryption.LOCKED, other.sync().encryption)
        assertEquals(1, other.library.nights.listNights().size)
        other.unlock(Secret.Passphrase(PASSPHRASE))
        assertEquals(Encryption.ONLY_MY_DEVICES, other.sync().encryption)
        assertEquals(library.nights.listNights(), other.library.nights.listNights())

        // Signing out forgets the key, and signing in with the password brings it back.
        sync.signOut()
        assertNull(library.encryptionKey.read())
        assertNull(sync.signIn(SERVER, username, PASSWORD, signUp = null))
        assertTrue(sync.synchronize())
        assertEquals(Encryption.ONLY_MY_DEVICES, sync.state.value.status?.encryption)

        assertNull(sync.allowServer())
        assertEquals(Encryption.SERVER, sync.state.value.status?.encryption)
        // The other phone already holds the key and can verify the change.
        assertEquals(Encryption.SERVER, other.sync().encryption)
        assertEquals(0, other.sync().waiting.toInt())
    }

    @Test
    fun asksForTheKeyWhenThePasswordDoesNotUnlock() {
        val username = createUsername()
        library.nights.addSampleNight(daysAgo = 1)
        assertNull(create(username))
        // Sign-in schedules the first sync, which creates the vault we are about to rotate.
        assertTrue(sync.synchronize())
        assertEquals(Encryption.SERVER, sync.state.value.status?.encryption)
        val recoveryKey = createRecoveryKey()
        val ways = NewWays(recoveryKey, passphrase = null, withPassword = false)
        assertNull(sync.rotateKey(PASSWORD, ways, closeToServer = true))
        sync.signOut()
        assertNull(sync.signIn(SERVER, username, PASSWORD, signUp = null))

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Start Sleep")
            openSettings()
            waitFor("Locked")
            press("Who Can Open My Data")
            press("Recovery Key")
            compose
                .onNode(hasText("Recovery Key") and hasSetTextAction())
                .performScrollTo()
                .performTextInput(recoveryKey)
            takeScreenshot("encryption-locked")
            press("Unlock")
            waitFor("Ways To Unlock")
        }
        assertEquals(Encryption.ONLY_MY_DEVICES, sync.state.value.status?.encryption)
    }

    @Test
    fun givesEveryAccountItsOwnData() {
        val (first, second) = createUsername() to createUsername()
        library.nights.addSampleNight(daysAgo = 1)
        library.alarms.save(alarm)
        assertNull(create(first))
        assertEquals(library, libraries.current.value)

        assertNotNull(sync.signIn(SERVER, first, "not the password", signUp = null))
        assertNull(create(second))
        val theirs = libraries.current.value
        assertTrue(theirs.nights.listNights().isEmpty())
        assertTrue(theirs.alarms.state.value.alarms.isEmpty())
        assertTrue(sync.synchronize())
        assertTrue(theirs.nights.listNights().isEmpty())

        assertNull(sync.signIn(SERVER, first, PASSWORD, signUp = null))
        assertEquals(library, libraries.current.value)
        assertEquals(1, library.nights.listNights().size)
        assertEquals(alarm, library.alarms.state.value.next?.alarm)

        // The night that is recorded would be lost with another library.
        library.nights.startNight(
            NightClock(0, startElapsedMs = 0, bootCount = 0),
            nap = false,
        )
        assertNotNull(sync.signIn(SERVER, second, PASSWORD, signUp = null))
        assertEquals(library, libraries.current.value)
        library.nights.deleteNight(checkNotNull(library.nights.findRunning()).id)
    }

    @Test
    fun keepsChangesWhileTheServerIsAway() {
        library.nights.addSampleNight(daysAgo = 1)
        assertNull(create(createUsername()))
        // The sync that follows a sign-in would put the address back that is changed below.
        compose.waitUntil(WAIT_MS) {
            library.account.state.value?.lastSyncMs != null && !sync.state.value.running
        }
        val account = checkNotNull(library.account.state.value)

        // Nothing listens there.
        library.account.save(account.copy(server = "http://localhost:9"))
        library.nights.addSampleNight(daysAgo = 2)
        assertFalse(sync.synchronize())
        assertNotNull(sync.state.value.problem)

        library.account.save(account)
        assertTrue(sync.synchronize())
        assertNull(sync.state.value.problem)
        assertEquals(0, sync.state.value.status?.waiting?.toInt())
        assertEquals(2, library.nights.listNights().size)
    }

    private fun create(username: String): String? {
        val setupToken = SETUP_TOKEN.takeIf {
            greet(HttpServer(SERVER, DeviceStore(Phone.app))).needsSetup
        }
        return sync.signIn(SERVER, username, PASSWORD, SignUp(setupToken))
    }

    private fun createUsername(): String = "sleeper_${UUID.randomUUID().toString().take(8)}"

    private fun takeScreenshot(name: String) {
        compose.waitForIdle()
        Phone.takeScreenshot(name)
    }

    private fun openSettings() {
        compose.onNodeWithContentDescription("Menu").performClick()
        waitFor("Settings")
        compose.onNodeWithText("Settings").performClick()
    }

    private fun fill(field: String, text: String) {
        waitFor(field)
        compose.onNodeWithText(field).performScrollTo().performTextInput(text)
    }

    private fun press(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun waitFor(text: String, timeoutMs: Long = WAIT_MS) =
        compose.waitUntil(timeoutMs) { isShown(text) }

    private fun isShown(text: String): Boolean =
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
}

/** A second phone with the same account. It lives in the app of the first and never rings. */
private class OtherPhone {
    val library = Library(Phone.app, "other-${UUID.randomUUID()}", SilentScheduler())
    private val server = HttpServer(SERVER, DeviceStore(Phone.app))
    private val storage = PhoneStorage(library, VaultMemoryStore(Phone.app, "${library.id}-memory"))
    private lateinit var token: String

    fun signIn(username: String) {
        val session = signIn(server, username, PASSWORD)
        token = session.token
        library.account.save(Account(SERVER, session.userId, username, token))
    }

    fun unlock(secret: Secret) = unlock(storage, server, token, secret)

    fun sync(): Status = synchronize(storage, server, token)
}
