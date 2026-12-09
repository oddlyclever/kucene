package com.oddlyclever.kucene

import kotlin.reflect.KClass

/**
 * Marker interface for dynamic attributes stored inside an [AttributeSource], matching Apache
 * Lucene's `org.apache.lucene.util.Attribute`.
 */
public interface Attribute

/**
 * Callback invoked for each attribute property during introspection, matching Apache Lucene's
 * `org.apache.lucene.util.AttributeReflector`.
 */
public fun interface AttributeReflector {
    /**
     * Receives one reflected attribute property.
     *
     * @param attClass [Attribute] interface declaring the property.
     * @param key Property name within [attClass].
     * @param value Current property value (possibly `null`).
     */
    public fun reflect(attClass: KClass<out Attribute>, key: String, value: Any?)
}

internal fun formatAttributeValue(value: Any?): String = when (value) {
    null -> "null"
    is ByteArray -> buildString(2 + 3 * value.size) {
        append('[')
        for (i in value.indices) {
            if (i > 0) append(' ')
            append((value[i].toInt() and 0xff).toString(16))
        }
        append(']')
    }
    else -> value.toString()
}

internal fun attributeClassName(attClass: KClass<out Attribute>): String =
    attClass.simpleName ?: "Attribute"

/**
 * Base class for concrete attribute state holders registered in an [AttributeSource], matching
 * Apache Lucene's `org.apache.lucene.util.AttributeImpl`.
 */
public abstract class AttributeImpl : Attribute {
    /**
     * Returns the [Attribute] interfaces implemented by this instance so [AttributeSource] can
     * register them in pure Kotlin Multiplatform without JVM reflection.
     */
    public open fun attributeInterfaces(): List<KClass<out Attribute>> = emptyList()

    /** Resets all properties held by this attribute implementation to their default values. */
    public abstract fun clear()

    /** Resets all properties to their end-of-stream values (defaults to [clear]). */
    public open fun end() {
        clear()
    }

    /**
     * Formats the current properties held by this attribute using [reflectWith].
     *
     * @param prependAttClass When `true`, prefixes each entry with `<InterfaceSimpleName>#`.
     */
    public fun reflectAsString(prependAttClass: Boolean): String {
        val buffer = StringBuilder()
        reflectWith { attClass, key, value ->
            if (buffer.isNotEmpty()) {
                buffer.append(',')
            }
            if (prependAttClass) {
                buffer.append(attributeClassName(attClass)).append('#')
            }
            buffer.append(key).append('=').append(formatAttributeValue(value))
        }
        return buffer.toString()
    }

    /** Reports all held properties and values to [reflector] in a fixed order. */
    public abstract fun reflectWith(reflector: AttributeReflector)

    /** Copies this instance's state into [target], which must support all implemented interfaces. */
    public abstract fun copyTo(target: AttributeImpl)

    /** Returns an independent deep copy of this attribute implementation. */
    public abstract fun clone(): AttributeImpl
}

/**
 * Factory creating [AttributeImpl] instances for requested [Attribute] interfaces, matching Apache
 * Lucene's `org.apache.lucene.util.AttributeFactory`.
 */
public abstract class AttributeFactory {
    /** Creates an [AttributeImpl] implementing [attClass]. */
    public abstract fun createAttributeInstance(attClass: KClass<out Attribute>): AttributeImpl

    public companion object {
        /**
         * Default [AttributeFactory] instantiating the standard `*Impl` classes from
         * `com.oddlyclever.kucene`.
         */
        public val DEFAULT_ATTRIBUTE_FACTORY: AttributeFactory = object : AttributeFactory() {
            override fun createAttributeInstance(attClass: KClass<out Attribute>): AttributeImpl =
                when (attClass) {
                    CharTermAttribute::class,
                    TermToBytesRefAttribute::class,
                    -> CharTermAttributeImpl()
                    BytesTermAttribute::class -> BytesTermAttributeImpl()
                    FlagsAttribute::class -> FlagsAttributeImpl()
                    KeywordAttribute::class -> KeywordAttributeImpl()
                    OffsetAttribute::class -> OffsetAttributeImpl()
                    PayloadAttribute::class -> PayloadAttributeImpl()
                    PositionIncrementAttribute::class -> PositionIncrementAttributeImpl()
                    PositionLengthAttribute::class -> PositionLengthAttributeImpl()
                    SentenceAttribute::class -> SentenceAttributeImpl()
                    TermFrequencyAttribute::class -> TermFrequencyAttributeImpl()
                    TypeAttribute::class -> TypeAttributeImpl()
                    BoostAttribute::class -> BoostAttributeImpl()
                    MaxNonCompetitiveBoostAttribute::class -> MaxNonCompetitiveBoostAttributeImpl()
                    else -> throw IllegalArgumentException(
                        "Could not find implementing class for ${attributeClassName(attClass)}",
                    )
                }
        }

        /**
         * Returns a factory that instantiates [implClass] via [constructor] for every [Attribute]
         * interface implemented by [implClass], delegating all other attribute requests to
         * [delegate].
         */
        public fun <A : AttributeImpl> getStaticImplementation(
            delegate: AttributeFactory,
            implClass: KClass<A>,
            constructor: () -> A,
        ): AttributeFactory {
            val supported: Set<KClass<out Attribute>> = constructor().attributeInterfaces().toSet()
            return object : AttributeFactory() {
                override fun createAttributeInstance(attClass: KClass<out Attribute>): AttributeImpl =
                    if (attClass in supported) {
                        constructor()
                    } else {
                        delegate.createAttributeInstance(attClass)
                    }
            }
        }
    }
}

/**
 * Container managing a set of [Attribute] instances and their snapshots ([State]), matching Apache
 * Lucene's `org.apache.lucene.util.AttributeSource`.
 */
public open class AttributeSource {
    /** Linked snapshot of all [AttributeImpl] instances in an [AttributeSource]. */
    public class State internal constructor(
        internal var attribute: AttributeImpl,
        internal var next: State? = null,
    ) {
        /** Returns a deep clone of this state chain. */
        public fun clone(): State = State(attribute.clone(), next?.clone())
    }

    private val attributes: LinkedHashMap<KClass<out Attribute>, AttributeImpl>
    private val attributeImpls: LinkedHashMap<KClass<out AttributeImpl>, AttributeImpl>
    private val currentState: Array<State?>
    private val factory: AttributeFactory

    /** Creates an [AttributeSource] backed by [AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY]. */
    public constructor() : this(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY)

    /** Creates an [AttributeSource] sharing attribute maps and state with [input]. */
    public constructor(input: AttributeSource) {
        this.attributes = input.attributes
        this.attributeImpls = input.attributeImpls
        this.currentState = input.currentState
        this.factory = input.factory
    }

    /** Creates an [AttributeSource] backed by [factory]. */
    public constructor(factory: AttributeFactory) {
        this.attributes = LinkedHashMap()
        this.attributeImpls = LinkedHashMap()
        this.currentState = arrayOfNulls(1)
        this.factory = factory
    }

    /** Returns the [AttributeFactory] used by this source. */
    public fun getAttributeFactory(): AttributeFactory = factory

    /** Iterates over registered [Attribute] interfaces in insertion order. */
    public fun getAttributeClassesIterator(): Iterator<KClass<out Attribute>> =
        attributes.keys.toList().iterator()

    /** Iterates over distinct [AttributeImpl] instances in insertion order. */
    public fun getAttributeImplsIterator(): Iterator<AttributeImpl> {
        val list = ArrayList<AttributeImpl>()
        var state = getCurrentState()
        while (state != null) {
            list.add(state.attribute)
            state = state.next
        }
        return list.iterator()
    }

    private fun getCurrentState(): State? {
        val existing = currentState[0]
        if (existing != null || !hasAttributes()) {
            return existing
        }
        val it = attributeImpls.values.iterator()
        if (!it.hasNext()) return null
        val head = State(it.next())
        var tail = head
        while (it.hasNext()) {
            val nextNode = State(it.next())
            tail.next = nextNode
            tail = nextNode
        }
        currentState[0] = head
        return head
    }

    /**
     * Registers a custom [AttributeImpl] instance and associates all of its
     * [AttributeImpl.attributeInterfaces] not already present in this source.
     */
    public fun addAttributeImpl(att: AttributeImpl) {
        val clazz = att::class
        if (attributeImpls.containsKey(clazz)) return
        val interfaces = att.attributeInterfaces()
        if (interfaces.isEmpty()) {
            currentState[0] = null
            attributeImpls[clazz] = att
            return
        }
        for (intf in interfaces) {
            if (!attributes.containsKey(intf)) {
                currentState[0] = null
                attributes[intf] = att
                attributeImpls[clazz] = att
            }
        }
    }

    /**
     * Returns the existing attribute implementing [attClass], or creates and registers a new
     * instance via [getAttributeFactory] if absent.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T : Attribute> addAttribute(attClass: KClass<T>): T {
        val existing = attributes[attClass]
        if (existing != null) {
            return existing as T
        }
        val created = factory.createAttributeInstance(attClass)
        addAttributeImpl(created)
        if (!attributes.containsKey(attClass)) {
            currentState[0] = null
            attributes[attClass] = created
            attributeImpls[created::class] = created
        }
        return attributes[attClass] as T
    }

    /** Reified convenience overload of [addAttribute]. */
    public inline fun <reified T : Attribute> addAttribute(): T = addAttribute(T::class)

    /** Returns `true` if at least one [Attribute] is registered in this source. */
    public fun hasAttributes(): Boolean = attributes.isNotEmpty()

    /** Returns `true` if [attClass] is registered in this source. */
    public fun hasAttribute(attClass: KClass<out Attribute>): Boolean = attributes.containsKey(attClass)

    /** Reified convenience overload of [hasAttribute]. */
    public inline fun <reified T : Attribute> hasAttribute(): Boolean = hasAttribute(T::class)

    /** Returns the registered instance for [attClass], or `null` if absent. */
    @Suppress("UNCHECKED_CAST")
    public fun <T : Attribute> getAttribute(attClass: KClass<T>): T? = attributes[attClass] as T?

    /** Reified convenience overload of [getAttribute]. */
    public inline fun <reified T : Attribute> getAttribute(): T? = getAttribute(T::class)

    /** Calls [AttributeImpl.clear] on every registered implementation. */
    public fun clearAttributes() {
        var state = getCurrentState()
        while (state != null) {
            state.attribute.clear()
            state = state.next
        }
    }

    /** Calls [AttributeImpl.end] on every registered implementation. */
    public fun endAttributes() {
        var state = getCurrentState()
        while (state != null) {
            state.attribute.end()
            state = state.next
        }
    }

    /** Removes all registered attribute interfaces and implementations. */
    public fun removeAllAttributes() {
        attributes.clear()
        attributeImpls.clear()
        currentState[0] = null
    }

    /** Captures a deep snapshot of all current attribute states, or `null` if none exist. */
    public fun captureState(): State? = getCurrentState()?.clone()

    /**
     * Restores all attribute states from a previously captured [state].
     *
     * @throws IllegalArgumentException if [state] contains an implementation class not present in
     *   this [AttributeSource].
     */
    public fun restoreState(state: State?) {
        var cur = state ?: return
        while (true) {
            val targetImpl = attributeImpls[cur.attribute::class]
                ?: throw IllegalArgumentException(
                    "State contains AttributeImpl of type " +
                        "${cur.attribute::class.simpleName} that is not in in this AttributeSource",
                )
            cur.attribute.copyTo(targetImpl)
            cur = cur.next ?: break
        }
    }

    /**
     * Formats all attributes in this source as a comma-separated string using [reflectWith].
     */
    public fun reflectAsString(prependAttClass: Boolean): String {
        val buffer = StringBuilder()
        reflectWith { attClass, key, value ->
            if (buffer.isNotEmpty()) {
                buffer.append(',')
            }
            if (prependAttClass) {
                buffer.append(attributeClassName(attClass)).append('#')
            }
            buffer.append(key).append('=').append(formatAttributeValue(value))
        }
        return buffer.toString()
    }

    /** Calls [AttributeImpl.reflectWith] for every attribute implementation in this source. */
    public fun reflectWith(reflector: AttributeReflector) {
        var state = getCurrentState()
        while (state != null) {
            state.attribute.reflectWith(reflector)
            state = state.next
        }
    }

    /** Returns an independent deep clone of this [AttributeSource] and all its attributes. */
    public fun cloneAttributes(): AttributeSource {
        val clone = AttributeSource(factory)
        if (hasAttributes()) {
            var state = getCurrentState()
            while (state != null) {
                val implClone = state.attribute.clone()
                clone.attributeImpls[implClone::class] = implClone
                state = state.next
            }
            for ((intf, impl) in attributes) {
                clone.attributes[intf] = clone.attributeImpls.getValue(impl::class)
            }
        }
        return clone
    }

    /**
     * Copies all attribute values from this source into [target].
     *
     * @throws IllegalArgumentException if [target] does not contain an implementation present here.
     */
    public fun copyTo(target: AttributeSource) {
        var state = getCurrentState()
        while (state != null) {
            val targetImpl = target.attributeImpls[state.attribute::class]
                ?: throw IllegalArgumentException(
                    "This AttributeSource contains AttributeImpl of type " +
                        "${state.attribute::class.simpleName} that is not in the target",
                )
            state.attribute.copyTo(targetImpl)
            state = state.next
        }
    }

    override fun equals(other: Any?): Boolean {
        if (other === this) return true
        if (other !is AttributeSource) return false
        if (!hasAttributes()) return !other.hasAttributes()
        if (!other.hasAttributes()) return false
        if (attributeImpls.size != other.attributeImpls.size) return false
        var thisState = getCurrentState()
        var otherState = other.getCurrentState()
        while (thisState != null && otherState != null) {
            if (otherState.attribute::class != thisState.attribute::class ||
                otherState.attribute != thisState.attribute
            ) {
                return false
            }
            thisState = thisState.next
            otherState = otherState.next
        }
        return true
    }

    override fun hashCode(): Int {
        var code = 0
        var state = getCurrentState()
        while (state != null) {
            code = code * 31 + state.attribute.hashCode()
            state = state.next
        }
        return code
    }

    override fun toString(): String =
        "${this::class.simpleName ?: "AttributeSource"}@${hashCode().toString(16)} ${reflectAsString(false)}"
}
