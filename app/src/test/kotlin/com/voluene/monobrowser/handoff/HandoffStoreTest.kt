package com.voluene.monobrowser.handoff

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HandoffStoreTest {
    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("handoff-store").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    /** A box that really changes the bytes (so a test can tell sealed from plain) and can lose its "key". */
    private class ReversingBox(private val works: Boolean = true) : SecretBox {
        override val kind: String get() = "test"
        override fun seal(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun open(sealed: ByteArray): ByteArray? = if (works) sealed.reversedArray() else null
    }

    private fun device(identity: Identity = Identity.create(), name: String = "Phone") =
        PairedDevice(identity.id, name, Pairing.toBase64Url(identity.publicKey), 1_700_000_000_000, listOf("192.168.1.20"), 40123, null)

    // ---- identity ----

    @Test fun identityIsCreatedOnceAndLoadedAgain() {
        val store = HandoffStore(dir, ReversingBox(), "Pixel")
        val first = store.loadIdentity()
        assertFalse(first.regenerated)
        val second = HandoffStore(dir, ReversingBox(), "Pixel").loadIdentity()
        assertFalse(second.regenerated)
        assertEquals(first.identity.id, second.identity.id)
        assertArrayEquals(first.identity.privateKey, second.identity.privateKey)
    }

    @Test fun thePrivateKeyIsNotInTheFileInTheClear() {
        val loaded = HandoffStore(dir, ReversingBox(), "Pixel").loadIdentity()
        val record = IdentityCodec.decode(File(dir, "identity.json").readText())!!
        assertEquals("test", record.kind)
        assertFalse(record.sealed.contentEquals(loaded.identity.privateKey))
    }

    @Test fun anIdentityThatCannotBeOpenedIsReplacedAndSaidSo() {
        val original = HandoffStore(dir, ReversingBox(), "Pixel").loadIdentity()
        val after = HandoffStore(dir, ReversingBox(works = false), "Pixel").loadIdentity()
        assertTrue(after.regenerated)
        assertNotEquals(original.identity.id, after.identity.id)
    }

    @Test fun aKeyStoredInTheClearIsKeptAndSealedWithTheNewBox() {
        val plain = HandoffStore(dir, PlainSecretBox(), "Pixel").loadIdentity()
        val sealed = HandoffStore(dir, ReversingBox(), "Pixel").loadIdentity()
        assertFalse(sealed.regenerated)
        assertEquals(plain.identity.id, sealed.identity.id)
        assertEquals("test", IdentityCodec.decode(File(dir, "identity.json").readText())!!.kind)
        assertEquals(plain.identity.id, HandoffStore(dir, ReversingBox(), "Pixel").loadIdentity().identity.id)
    }

    @Test fun aDamagedIdentityFileMakesANewOne() {
        File(dir, "identity.json").writeText("{not json")
        assertTrue(HandoffStore(dir, PlainSecretBox(), "Pixel").loadIdentity().regenerated)
    }

    // ---- devices ----

    @Test fun pairedDevicesSurviveARoundTrip() {
        val store = HandoffStore(dir, PlainSecretBox(), "Pixel")
        assertEquals(emptyList<PairedDevice>(), store.loadDevices())
        val a = device(name = "Laptop")
        val b = device(name = "Tablet").copy(addrs = listOf("10.0.0.5", "fd00::5"), port = null, lastSeen = 1234)
        store.saveDevices(listOf(a, b))
        assertEquals(listOf(a, b), HandoffStore(dir, PlainSecretBox(), "Pixel").loadDevices())
    }

    @Test fun anEntryWhoseIdDoesNotMatchItsKeyIsDropped() {
        val good = device()
        val liar = device().copy(id = Identity.create().id)
        val decoded = DevicesCodec.decode(DevicesCodec.encode(listOf(liar, good)))
        assertEquals(listOf(good.id), decoded.map { it.id })
    }

    @Test fun addressesAndPortsAreValidatedOnLoad() {
        val d = device().copy(addrs = listOf("127.0.0.1", "0.0.0.0", "239.1.1.1", "192.168.1.9", "not an address", "192.168.1.9"), port = 70000)
        val loaded = DevicesCodec.decode(DevicesCodec.encode(listOf(d))).single()
        assertEquals(listOf("192.168.1.9"), loaded.addrs)
        assertNull(loaded.port)
    }

    @Test fun duplicatesAreMergedAndTheListIsCapped() {
        val same = device()
        assertEquals(1, DevicesCodec.decode(DevicesCodec.encode(listOf(same, same.copy(name = "Again")))).size)
        val many = List(DevicesCodec.MAX_DEVICES + 5) { device() }
        assertEquals(DevicesCodec.MAX_DEVICES, DevicesCodec.decode(DevicesCodec.encode(many)).size)
    }

    @Test fun garbageIsAnEmptyList() {
        assertEquals(emptyList<PairedDevice>(), DevicesCodec.decode("nope"))
        assertEquals(emptyList<PairedDevice>(), DevicesCodec.decode("""{"devices":"x"}"""))
        assertEquals(emptyList<PairedDevice>(), DevicesCodec.decode("""{"devices":[1,"a",{"id":5}]}"""))
    }

    // ---- settings ----

    @Test fun theFeatureIsOffByDefaultAndNamedAfterTheModel() {
        val settings = HandoffStore(dir, PlainSecretBox(), "Pixel 9").loadSettings()
        assertFalse(settings.enabled)
        assertEquals("Pixel 9", settings.deviceName)
        assertNull(settings.port)
    }

    @Test fun settingsRoundTrip() {
        val store = HandoffStore(dir, PlainSecretBox(), "Pixel")
        store.saveSettings(HandoffSettings(true, "Kitchen tablet", 45000))
        assertEquals(HandoffSettings(true, "Kitchen tablet", 45000), HandoffStore(dir, PlainSecretBox(), "Pixel").loadSettings())
    }

    @Test fun badSettingsFallBackToTheDefaults() {
        val d = HandoffStore.SettingsCodec.decode("""{"enabled":"yes","name":5,"port":99999}""", "Pixel")
        assertEquals(HandoffSettings(false, "Pixel", null), d)
        assertEquals(HandoffSettings(false, "Pixel", null), HandoffStore.SettingsCodec.decode("###", "Pixel"))
        assertEquals(HandoffSettings(false, "Pixel", null), HandoffStore.SettingsCodec.decode(null, "Pixel"))
    }

    @Test fun wipeRemovesEverything() {
        val store = HandoffStore(dir, PlainSecretBox(), "Pixel")
        store.loadIdentity(); store.saveDevices(listOf(device())); store.saveSettings(HandoffSettings(true, "X"))
        store.wipe()
        assertEquals(0, dir.listFiles().orEmpty().size)
    }
}
