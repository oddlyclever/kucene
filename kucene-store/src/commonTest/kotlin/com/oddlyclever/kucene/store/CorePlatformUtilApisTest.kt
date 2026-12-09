package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@IgnoreRandomChains(reason = "Test fixture annotated with IgnoreRandomChains")
@SuppressForbidden(reason = "Test fixture exercising SuppressForbidden annotation")
private class AnnotatedComponent(var informed: Boolean = false) : ResourceLoaderAware {
    override fun inform(loader: ResourceLoader) {
        val loaded = loader.openResource("sample.txt")
        informed = loaded.isNotEmpty()
    }
}

private open class BaseMethodTarget
private open class SubMethodTarget : BaseMethodTarget()
private class LeafMethodTarget : SubMethodTarget()

private class IdentityKey(val value: Int) {
    override fun equals(other: Any?): Boolean = other is IdentityKey && other.value == value
    override fun hashCode(): Int = value
}

class CorePlatformUtilApisTest {
    @Test
    fun resourceLoadersResolveResourcesClassesAndAwareCallbacks() {
        val raw = "hello".encodeToByteArray()
        val cpLoader = ClasspathResourceLoader(
            owner = CorePlatformUtilApisTest::class,
            resources = mapOf("initial.txt" to raw),
        )
        raw[0] = 'X'.code.toByte()
        assertContentEquals("hello".encodeToByteArray(), cpLoader.openResource("initial.txt"))

        cpLoader.registerResource("sample.txt", "data".encodeToByteArray())
        cpLoader.registerClass("AnnotatedComponent", AnnotatedComponent::class) { AnnotatedComponent() }

        assertEquals(AnnotatedComponent::class, cpLoader.findClass("AnnotatedComponent", ResourceLoaderAware::class))
        val instance = cpLoader.newInstance("AnnotatedComponent", AnnotatedComponent::class)
        assertFalse(instance.informed)
        instance.inform(cpLoader)
        assertTrue(instance.informed)

        assertFailsWith<IllegalArgumentException> { cpLoader.openResource("missing.txt") }
        assertFailsWith<IllegalArgumentException> { cpLoader.findClass("Missing", Any::class) }
        assertFailsWith<IllegalArgumentException> { cpLoader.newInstance("Missing", Any::class) }

        val modLoader = ModuleResourceLoader("test.module")
        assertEquals("test.module", modLoader.moduleName)
        modLoader.registerResource("sample.txt", "mod".encodeToByteArray())
        modLoader.registerClass("AnnotatedComponent", AnnotatedComponent::class) { AnnotatedComponent() }
        assertContentEquals("mod".encodeToByteArray(), modLoader.openResource("sample.txt"))
        assertEquals(AnnotatedComponent::class, modLoader.findClass("AnnotatedComponent", Any::class))
        val modInstance = modLoader.newInstance("AnnotatedComponent", AnnotatedComponent::class)
        modInstance.inform(modLoader)
        assertTrue(modInstance.informed)
    }

    @Test
    fun classLoaderUtilsAndAnnotationsAndConstants() {
        val objA = "loaderA"
        val objB = "loaderB"
        assertTrue(ClassLoaderUtils.isParentClassLoader(objA, objA))
        assertTrue(ClassLoaderUtils.isParentClassLoader(null, objB))
        assertTrue(ClassLoaderUtils.isParentClassLoader(objA, null))
        assertFalse(ClassLoaderUtils.isParentClassLoader(objA, objB))

        assertTrue(Constants.JRE_IS_64BIT)
        assertEquals(ReadAdvice.NORMAL, Constants.DEFAULT_READADVICE)
        assertEquals(Constants.JVM_VENDOR, Constants.JAVA_VENDOR)
    }

    @Test
    fun closeableThreadLocalLifecycle() {
        var initCalls = 0
        val tl = object : CloseableThreadLocal<String>() {
            override fun initialValue(): String {
                initCalls++
                return "default-$initCalls"
            }
        }
        assertEquals("default-1", tl.get())
        assertEquals("default-1", tl.get())
        assertEquals(1, initCalls)

        tl.set("updated")
        assertEquals("updated", tl.get())
        tl.set(null)
        assertNull(tl.get())

        tl.close()
        assertFailsWith<AlreadyClosedException> { tl.get() }
        assertFailsWith<AlreadyClosedException> { tl.set("after-close") }
    }

    @Test
    fun commandLineUtilDirectoryResolution() {
        assertEquals(FSDirectory::class, CommandLineUtil.loadDirectoryClass("FSDirectory"))
        assertEquals(FSDirectory::class, CommandLineUtil.loadDirectoryClass("org.apache.lucene.store.MMapDirectory"))
        assertEquals(NIOFSDirectory::class, CommandLineUtil.loadDirectoryClass("NIOFSDirectory"))
        assertEquals(ByteBuffersDirectory::class, CommandLineUtil.loadDirectoryClass("ByteBuffersDirectory"))
        assertFailsWith<IllegalArgumentException> { CommandLineUtil.loadDirectoryClass("NoSuchDirectory") }

        assertEquals(FSDirectory::class, CommandLineUtil.loadFSDirectoryClass("org.apache.lucene.store.FSDirectory"))
        assertEquals(NIOFSDirectory::class, CommandLineUtil.loadFSDirectoryClass("org.apache.lucene.store.NIOFSDirectory"))
        assertFailsWith<IllegalArgumentException> { CommandLineUtil.loadFSDirectoryClass("ByteBuffersDirectory") }
    }

    @Test
    fun javaLoggingInfoStreamNamedThreadFactoryAndSameThreadExecutor() {
        val sinkRecords = ArrayList<Triple<String, String, String>>()
        val stream = JavaLoggingInfoStream(
            loggerNameMapper = { component -> "custom.$component" },
            level = "FINE",
            sink = { logger, level, msg -> sinkRecords.add(Triple(logger, level, msg)) },
        )
        assertTrue(stream.isEnabled("IW"))
        stream.message("IW", "flushing segment")
        assertEquals(listOf("FINE [custom.IW]: flushing segment"), stream.capturedMessages())
        assertEquals(listOf(Triple("custom.IW", "FINE", "flushing segment")), sinkRecords)

        stream.close()
        assertFalse(stream.isEnabled("IW"))
        stream.message("IW", "ignored")
        assertEquals(1, stream.capturedMessages().size)

        val defaultStream = JavaLoggingInfoStream()
        defaultStream.message("DW", "started")
        assertEquals(listOf("INFO [org.apache.lucene.DW]: started"), defaultStream.capturedMessages())

        val componentStream = JavaLoggingInfoStream("my.logger", "WARN")
        componentStream.message("ANY", "note")
        assertEquals(listOf("WARN [my.logger]: note"), componentStream.capturedMessages())

        val tf = NamedThreadFactory("worker")
        assertEquals("worker-1", tf.nextThreadName())
        var ran = false
        val (threadName, task) = tf.newThread { ran = true }
        assertEquals("worker-2", threadName)
        task()
        assertTrue(ran)

        val exec = SameThreadExecutorService()
        assertFalse(exec.isShutdown())
        assertFalse(exec.isTerminated())
        assertTrue(exec.awaitTermination(10L))
        var count = 0
        exec.execute { count++ }
        assertEquals(1, count)
        assertEquals(emptyList(), exec.shutdownNow())
        assertTrue(exec.isShutdown())
        assertTrue(exec.isTerminated())
        assertTrue(exec.awaitTermination(0L))
        assertFailsWith<IllegalStateException> { exec.execute { count++ } }
    }

    @Test
    fun virtualMethodDistanceTracking() {
        val m1 = VirtualMethod(BaseMethodTarget::class, "first")
        val m2 = VirtualMethod(BaseMethodTarget::class, "second", Int::class)
        assertEquals(0, m1.getImplementationDistance(LeafMethodTarget::class))
        assertFalse(m1.isOverriddenAsOf(LeafMethodTarget::class))

        m1.registerOverride(SubMethodTarget::class, distance = 1)
        m2.registerOverride(SubMethodTarget::class, distance = 2)
        assertEquals(1, m1.getImplementationDistance(SubMethodTarget::class))
        assertTrue(m1.isOverriddenAsOf(SubMethodTarget::class))
        assertTrue(VirtualMethod.compareImplementationDistance(SubMethodTarget::class, m1, m2) < 0)
        assertFailsWith<IllegalArgumentException> { m1.registerOverride(LeafMethodTarget::class, distance = -1) }
    }

    @Test
    fun weakIdentityMapUsesReferenceIdentityAndNullableKeys() {
        for (map in listOf(
            WeakIdentityMap.newHashMap<IdentityKey?, String>(reapOnRead = true),
            WeakIdentityMap.newConcurrentHashMap<IdentityKey?, String>(reapOnRead = false),
        )) {
            assertTrue(map.isEmpty())
            val k1 = IdentityKey(42)
            val k2 = IdentityKey(42)
            assertEquals(k1, k2)

            assertNull(map.put(k1, "first"))
            assertNull(map.put(k2, "second"))
            assertNull(map.put(null, "null-val"))
            assertEquals(3, map.size())
            assertFalse(map.isEmpty())

            assertTrue(map.containsKey(k1))
            assertTrue(map.containsKey(k2))
            assertTrue(map.containsKey(null))
            assertEquals("first", map.get(k1))
            assertEquals("second", map.get(k2))
            assertEquals("null-val", map.get(null))

            assertEquals("first", map.put(k1, "first-updated"))
            assertEquals("first-updated", map.get(k1))
            assertEquals(3, map.size())

            val keys = map.keyIterator().asSequence().toList()
            val values = map.valueIterator().asSequence().toList()
            assertEquals(3, keys.size)
            assertEquals(setOf("first-updated", "second", "null-val"), values.toSet())

            map.reap()
            assertEquals("second", map.remove(k2))
            assertFalse(map.containsKey(k2))
            assertEquals("null-val", map.remove(null))
            assertFalse(map.containsKey(null))
            assertEquals(1, map.size())

            map.clear()
            assertTrue(map.isEmpty())
            assertEquals(0, map.size())
        }
    }
}
