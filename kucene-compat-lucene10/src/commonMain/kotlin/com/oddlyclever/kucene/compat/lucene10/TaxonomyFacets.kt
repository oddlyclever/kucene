package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.index.ParallelTaxonomyArrays
import com.oddlyclever.kucene.store.index.TaxonomyReader
import com.oddlyclever.kucene.store.index.TaxonomyWriter

/**
 * Category path to attach to a [Lucene10Document] via [TaxonomyFacetsConfig.buildFields], matching
 * Apache Lucene's `org.apache.lucene.facet.FacetField`.
 */
public data class FacetFieldSpec(
    public val dim: String,
    public val path: List<String>,
) {
    /** Convenience constructor accepting vararg [path] components. */
    public constructor(dim: String, vararg path: String) : this(dim, path.toList())

    init {
        verifyLabel(dim)
        require(path.isNotEmpty()) { "path must have at least one component" }
        for (p in path) {
            verifyLabel(p)
        }
    }

    public companion object {
        /**
         * Validates that [label] is non-empty, matching Apache Lucene's `FacetField.verifyLabel`.
         */
        public fun verifyLabel(label: String) {
            require(label.isNotEmpty()) { "empty or null components not allowed; got: $label" }
        }
    }
}

/**
 * Alias for [FacetFieldSpec], matching Apache Lucene's `org.apache.lucene.facet.FacetField`.
 */
public typealias FacetField = FacetFieldSpec

/**
 * Per-dimension configuration for taxonomy facets, matching Apache Lucene's `FacetsConfig`.
 */
public class TaxonomyFacetsConfig {
    /** Per-dimension taxonomy indexing flags. */
    public data class DimConfig(
        public var indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
        public var hierarchical: Boolean = false,
        public var multiValued: Boolean = false,
        public var requireDimCount: Boolean = false,
    )

    private val fieldTypes: HashMap<String, DimConfig> = HashMap()
    private val configuredDims: HashSet<String> = HashSet()

    /** Returns the [DimConfig] for [dimName], or default settings if unconfigured. */
    public fun getDimConfig(dimName: String): DimConfig =
        fieldTypes[dimName] ?: DEFAULT_DIM_CONFIG

    /** Returns `true` if [dimName] was explicitly configured. */
    public fun isDimConfigured(dimName: String): Boolean = dimName in configuredDims

    /** Returns a snapshot of explicitly configured dimensions and their configs. */
    public fun dimConfigs(): Map<String, DimConfig> = fieldTypes.toMap()

    /** Configures whether [dimName] indexes hierarchical paths. */
    public fun setHierarchical(dimName: String, hierarchical: Boolean) {
        configuredDims.add(dimName)
        fieldTypes.getOrPut(dimName) { DimConfig() }.hierarchical = hierarchical
    }

    /** Returns `true` if [dimName] is configured as hierarchical. */
    public fun isHierarchical(dimName: String): Boolean = getDimConfig(dimName).hierarchical

    /** Configures whether [dimName] may occur multiple times per document. */
    public fun setMultiValued(dimName: String, multiValued: Boolean) {
        configuredDims.add(dimName)
        fieldTypes.getOrPut(dimName) { DimConfig() }.multiValued = multiValued
    }

    /** Returns `true` if [dimName] is configured as multi-valued. */
    public fun isMultiValued(dimName: String): Boolean = getDimConfig(dimName).multiValued

    /** Configures whether bare dimension ordinals are stored for counting [dimName]. */
    public fun setRequireDimCount(dimName: String, requireDimCount: Boolean) {
        configuredDims.add(dimName)
        fieldTypes.getOrPut(dimName) { DimConfig() }.requireDimCount = requireDimCount
    }

    /** Returns `true` if [dimName] records dimension-level counts. */
    public fun isRequireDimCount(dimName: String): Boolean = getDimConfig(dimName).requireDimCount

    /** Overrides the doc-values / drill-down field name for [dimName]. */
    public fun setIndexFieldName(dimName: String, indexFieldName: String) {
        require(indexFieldName.isNotEmpty()) { "indexFieldName must not be empty" }
        configuredDims.add(dimName)
        fieldTypes.getOrPut(dimName) { DimConfig() }.indexFieldName = indexFieldName
    }

    /** Returns the index field name configured for [dimName]. */
    public fun getIndexFieldName(dimName: String): String = getDimConfig(dimName).indexFieldName

    /**
     * Registers each category path in [taxoWriter] and builds the corresponding sorted-numeric
     * ordinal doc-values fields and drill-down keyword fields for a document.
     */
    public fun buildFields(
        taxoWriter: TaxonomyWriter,
        vararg facets: FacetFieldSpec,
    ): List<IndexableField> = buildFields(taxoWriter, facets.toList())

    /**
     * Registers each category path in [taxoWriter] and builds the corresponding sorted-numeric
     * ordinal doc-values fields and drill-down keyword fields for a document.
     */
    public fun buildFields(
        taxoWriter: TaxonomyWriter,
        facets: List<FacetFieldSpec>,
    ): List<IndexableField> {
        if (facets.isEmpty()) return emptyList()

        val byField = LinkedHashMap<String, MutableList<FacetFieldSpec>>()
        for (spec in facets) {
            val fieldName = getIndexFieldName(spec.dim)
            byField.getOrPut(fieldName) { ArrayList() }.add(spec)
        }

        val out = ArrayList<IndexableField>()
        for ((indexFieldName, specs) in byField) {
            val ordinals = ArrayList<Int>()
            for (spec in specs) {
                val cfg = getDimConfig(spec.dim)
                if (spec.path.size > 1 && !cfg.hierarchical) {
                    throw IllegalArgumentException(
                        "dimension \"${spec.dim}\" is not hierarchical yet has ${spec.path.size} components",
                    )
                }
                val fullPath = buildList(1 + spec.path.size) {
                    add(spec.dim)
                    addAll(spec.path)
                }
                val ordinal = taxoWriter.addCategory(fullPath)
                ordinals.add(ordinal)

                if (cfg.multiValued && (cfg.hierarchical || cfg.requireDimCount)) {
                    var parent = taxoWriter.getParent(ordinal)
                    while (parent > TaxonomyConstants.ROOT_ORDINAL) {
                        ordinals.add(parent)
                        parent = taxoWriter.getParent(parent)
                    }
                    if (!cfg.requireDimCount && ordinals.isNotEmpty()) {
                        // Drop the bare dimension ordinal when requireDimCount is false.
                        ordinals.removeAt(ordinals.lastIndex)
                    }
                }

                // Index drill-down terms for full path and all ancestor prefixes (ALL mode).
                for (len in 1..fullPath.size) {
                    val encoded = SortedSetFacetCounts.pathToString(fullPath.subList(0, len))
                    out.add(IndexableField.Indexed.keyword(indexFieldName, encoded))
                }
            }

            ordinals.sort()
            var prev = -1
            for (ord in ordinals) {
                if (ord > prev) {
                    out.add(IndexableField.DocValue.sortedNumeric(indexFieldName, ord.toLong()))
                    prev = ord
                }
            }
        }
        return out
    }

    private companion object {
        val DEFAULT_DIM_CONFIG = DimConfig()
    }
}

/**
 * Shared constants matching Apache Lucene's `DirectoryTaxonomyWriter`, `DirectoryTaxonomyReader`,
 * and `Consts`.
 */
public object TaxonomyConstants {
    /** Full encoded path field (`"$full_path$"`). */
    public const val FULL_PATH_FIELD: String = "\$full_path\$"

    /** Parent ordinal numeric doc-values field (`"$parent_ndv$"`). */
    public const val PARENT_ORDINAL_FIELD: String = "\$parent_ndv\$"

    /** Segment commit userData key storing the taxonomy epoch in hex (`"index.epoch"`). */
    public const val INDEX_EPOCH: String = "index.epoch"

    /** Ordinal reserved for the root node (`0`). */
    public const val ROOT_ORDINAL: Int = 0

    /** Sentinel ordinal returned when a category path or parent does not exist (`-1`). */
    public const val INVALID_ORDINAL: Int = -1
}

/**
 * Read-only reader over an Apache Lucene `DirectoryTaxonomyWriter` sidecar index, loading category
 * paths, ordinals, and parent/child/sibling taxonomy arrays.
 */
public class DirectoryTaxonomyReader private constructor(
    private val reader: Lucene10IndexReader,
    private val parentsArray: IntArray,
    private val childrenArray: IntArray,
    private val siblingsArray: IntArray,
    private val pathsArray: Array<List<String>>,
    private val pathToOrdinal: HashMap<List<String>, Int>,
    /** Epoch identifier from the underlying taxonomy commit or writer (`-1` when absent). */
    public val taxonomyEpoch: Long,
    private val sourceDirectory: Directory?,
    private val sourceWriter: DirectoryTaxonomyWriter?,
    private val openedCommitGen: Long,
    private val openedWriterVersion: Long,
) : TaxonomyReader {
    private val parallelArrays: ParallelTaxonomyArrays =
        ParallelTaxonomyArrays.of(parentsArray, childrenArray, siblingsArray)
    private var refCount: Int = 1
    private var closed: Boolean = false
    private var cacheSizeHint: Int = 4000

    private fun ensureOpen() {
        if (refCount <= 0) {
            throw IllegalStateException("this DirectoryTaxonomyReader is closed")
        }
    }

    /** Total number of category ordinals (including the root ordinal `0`). */
    override val size: Int get() = parentsArray.size

    /** Returns the ordinal for [path], or [TaxonomyConstants.INVALID_ORDINAL] if absent. */
    override fun getOrdinal(path: List<String>): Int {
        ensureOpen()
        return pathToOrdinal[path] ?: TaxonomyConstants.INVALID_ORDINAL
    }

    /** Returns the ordinal for `(dim, *path)`, or [TaxonomyConstants.INVALID_ORDINAL] if absent. */
    public fun getOrdinal(dim: String, vararg path: String): Int =
        getOrdinal(buildList(1 + path.size) {
            add(dim)
            addAll(path)
        })

    /** Returns the category components for [ordinal], or `null` if [ordinal] is out of range. */
    override fun getPath(ordinal: Int): List<String>? {
        ensureOpen()
        return if (ordinal in pathsArray.indices) pathsArray[ordinal] else null
    }

    /** Returns the parent ordinal of [ordinal], or [TaxonomyConstants.INVALID_ORDINAL] for root. */
    override fun getParent(ordinal: Int): Int {
        ensureOpen()
        require(ordinal in parentsArray.indices) {
            "ordinal out of bounds: $ordinal (size=$size)"
        }
        return parentsArray[ordinal]
    }

    /** Returns the parent ordinal array indexed by category ordinal. */
    override fun parents(): IntArray {
        ensureOpen()
        return parentsArray.copyOf()
    }

    /** Returns the first-child ordinal array indexed by category ordinal. */
    override fun children(): IntArray {
        ensureOpen()
        return childrenArray.copyOf()
    }

    /** Returns the next-sibling ordinal array indexed by category ordinal. */
    override fun siblings(): IntArray {
        ensureOpen()
        return siblingsArray.copyOf()
    }

    /**
     * Returns [ParallelTaxonomyArrays] wrapping this reader's parent, child, and sibling arrays,
     * matching Lucene's `DirectoryTaxonomyReader.getParallelTaxonomyArrays()`.
     */
    override fun getParallelTaxonomyArrays(): ParallelTaxonomyArrays {
        ensureOpen()
        return parallelArrays
    }

    /** Returns the underlying [Lucene10IndexReader] backing this taxonomy reader. */
    public fun getInternalIndexReader(): Lucene10IndexReader = reader

    /** Returns bulk category ordinals for every path in [categoryPaths]. */
    override fun getBulkOrdinals(categoryPaths: List<List<String>>): IntArray {
        ensureOpen()
        return IntArray(categoryPaths.size) { i -> getOrdinal(categoryPaths[i]) }
    }

    /**
     * Returns category paths for each ordinal in [ordinals] (or `null` for out-of-range ordinals),
     * matching Lucene's `DirectoryTaxonomyReader.getBulkPath`.
     */
    override fun getBulkPath(ordinals: IntArray): List<List<String>?> {
        ensureOpen()
        return ordinals.map { getPath(it) }
    }

    /** Returns commit user metadata stored on this taxonomy snapshot. */
    override fun getCommitUserData(): Map<String, String> {
        ensureOpen()
        return reader.commit.userData.toMap()
    }

    /** Configures the label-cache capacity hint for this taxonomy reader. */
    public fun setCacheSize(size: Int) {
        ensureOpen()
        require(size >= 0) { "cache size must be non-negative (got: $size)" }
        cacheSizeHint = size
    }

    override fun getRefCount(): Int = refCount

    override fun incRef() {
        ensureOpen()
        refCount++
    }

    override fun tryIncRef(): Boolean {
        if (refCount <= 0) return false
        refCount++
        return true
    }

    override fun decRef() {
        ensureOpen()
        val next = --refCount
        if (next == 0) {
            closed = true
            reader.close()
        }
    }

    override fun doOpenIfChanged(): DirectoryTaxonomyReader? {
        ensureOpen()
        return openIfChanged(this)
    }

    override fun close() {
        if (!closed) {
            closed = true
            if (refCount > 0) decRef()
        }
    }

    public companion object {
        /** Opens a taxonomy index stored in [directory] (written by Lucene or [DirectoryTaxonomyWriter]). */
        public fun open(directory: Directory): DirectoryTaxonomyReader {
            val indexReader = Lucene10IndexReader.open(directory)
            val epoch = indexReader.commit.userData[TaxonomyConstants.INDEX_EPOCH]?.toLongOrNull(16) ?: -1L
            return fromIndexReader(
                indexReader = indexReader,
                epoch = epoch,
                sourceDirectory = directory,
                sourceWriter = null,
                openedWriterVersion = -1L,
            )
        }

        /** Opens a near-real-time taxonomy reader over [taxoWriter], including uncommitted categories. */
        public fun open(taxoWriter: DirectoryTaxonomyWriter): DirectoryTaxonomyReader =
            taxoWriter.openReader()

        /**
         * Reopens a fresh [DirectoryTaxonomyReader] if categories or epochs changed since [oldReader]
         * was opened, or returns `null` if nothing changed, matching Apache Lucene's
         * `TaxonomyReader.openIfChanged`.
         */
        public fun openIfChanged(oldReader: DirectoryTaxonomyReader): DirectoryTaxonomyReader? {
            val writer = oldReader.sourceWriter
            if (writer != null) {
                if (writer.changeVersion == oldReader.openedWriterVersion) return null
                return writer.openReader()
            }
            val dir = oldReader.sourceDirectory ?: return null
            val latestGen = SegmentInfos.lastCommitGeneration(dir.listAll())
            if (latestGen == oldReader.openedCommitGen) return null
            return open(dir)
        }

        internal fun fromIndexReader(
            indexReader: Lucene10IndexReader,
            epoch: Long,
            sourceDirectory: Directory? = null,
            sourceWriter: DirectoryTaxonomyWriter? = null,
            openedWriterVersion: Long = -1L,
        ): DirectoryTaxonomyReader {
            val totalDocs = indexReader.segments.sumOf { it.maxDoc }
            val parents = IntArray(totalDocs) { TaxonomyConstants.INVALID_ORDINAL }
            val paths = Array<List<String>>(totalDocs) { emptyList() }
            val pathToOrd = HashMap<List<String>, Int>(maxOf(16, totalDocs * 2))

            var base = 0
            for (seg in indexReader.segments) {
                val parentDv = seg.docValues(TaxonomyConstants.PARENT_ORDINAL_FIELD) as? DocValuesField.Numeric
                if (parentDv != null) {
                    for ((i, doc) in parentDv.docs.withIndex()) {
                        parents[base + doc] = parentDv.values[i].toInt()
                    }
                }
                val pathDv = seg.docValues(TaxonomyConstants.FULL_PATH_FIELD) as? DocValuesField.Binary
                if (pathDv != null) {
                    for ((i, doc) in pathDv.docs.withIndex()) {
                        val raw = pathDv.values[i].decodeToString()
                        val parts = if (raw.isEmpty()) emptyList() else SortedSetFacetCounts.stringToPath(raw)
                        val ord = base + doc
                        paths[ord] = parts
                        pathToOrd[parts] = ord
                    }
                }
                base += seg.maxDoc
            }

            if (totalDocs > 0) {
                parents[0] = TaxonomyConstants.INVALID_ORDINAL
            }

            val children = IntArray(totalDocs) { TaxonomyConstants.INVALID_ORDINAL }
            val siblings = IntArray(totalDocs) { TaxonomyConstants.INVALID_ORDINAL }
            for (ord in 1 until totalDocs) {
                val parent = parents[ord]
                if (parent in 0 until totalDocs) {
                    siblings[ord] = children[parent]
                    children[parent] = ord
                }
            }

            return DirectoryTaxonomyReader(
                reader = indexReader,
                parentsArray = parents,
                childrenArray = children,
                siblingsArray = siblings,
                pathsArray = paths,
                pathToOrdinal = pathToOrd,
                taxonomyEpoch = epoch,
                sourceDirectory = sourceDirectory,
                sourceWriter = sourceWriter,
                openedCommitGen = indexReader.commit.generation,
                openedWriterVersion = openedWriterVersion,
            )
        }
    }
}

/**
 * Appends unique category paths into a sidecar Lucene taxonomy directory with monotonically
 * assigned ordinal doc IDs, binary-compatible with Apache Lucene's `DirectoryTaxonomyWriter`.
 */
public open class DirectoryTaxonomyWriter(
    /** The [Directory] holding this taxonomy index. */
    public val directory: Directory,
) : TaxonomyWriter {
    /**
     * Maps original category ordinals from a source taxonomy directory to their ordinals in a
     * destination taxonomy during [addTaxonomy], matching `DirectoryTaxonomyWriter.OrdinalMap`.
     */
    public interface OrdinalMap {
        /** Sets the number of ordinals in the source taxonomy (`0 until size`). */
        public fun setSize(size: Int)

        /** Records that [origOrdinal] in the source taxonomy maps to [newOrdinal] in destination. */
        public fun addMapping(origOrdinal: Int, newOrdinal: Int)

        /** Signals that all mappings have been added. */
        public fun addDone()

        /** Returns the dense mapping array where `map[origOrdinal] == newOrdinal`. */
        public fun getMap(): IntArray
    }

    /** In-memory [OrdinalMap] implementation, matching `DirectoryTaxonomyWriter.MemoryOrdinalMap`. */
    public class MemoryOrdinalMap : OrdinalMap {
        private var map: IntArray = IntArray(0)

        override fun setSize(size: Int) {
            map = IntArray(size)
        }

        override fun addMapping(origOrdinal: Int, newOrdinal: Int) {
            map[origOrdinal] = newOrdinal
        }

        override fun addDone(): Unit = Unit

        override fun getMap(): IntArray = map
    }

    /**
     * Directory-backed [OrdinalMap] persisting ordinal remappings in [Directory] rather than on
     * heap, matching `DirectoryTaxonomyWriter.DiskOrdinalMap`.
     */
    public class DiskOrdinalMap(
        private val directory: Directory = ByteBuffersDirectory(),
        private val fileName: String = "taxo_ordmap.bin",
    ) : OrdinalMap {
        private var size: Int = 0
        private var out: com.oddlyclever.kucene.store.IndexOutput? = null

        override fun setSize(size: Int) {
            this.size = size
            out?.close()
            out = directory.createOutput(fileName, IOContext.DEFAULT).also { o ->
                o.writeInt(size)
            }
        }

        override fun addMapping(origOrdinal: Int, newOrdinal: Int) {
            val active = checkNotNull(out) { "setSize must be called before addMapping" }
            active.writeInt(origOrdinal)
            active.writeInt(newOrdinal)
        }

        override fun addDone() {
            out?.close()
            out = null
        }

        override fun getMap(): IntArray {
            out?.let {
                it.close()
                out = null
            }
            return directory.openInput(fileName, IOContext.DEFAULT).use { inp ->
                val n = inp.readInt()
                val arr = IntArray(n)
                repeat(n) {
                    val orig = inp.readInt()
                    val mapped = inp.readInt()
                    if (orig in arr.indices) arr[orig] = mapped
                }
                arr
            }
        }
    }

    /** Category path cache interface exposed by [getCache]. */
    public interface WriterCache : AutoCloseable {
        /** Cached ordinal for [path], or `-1` on miss. */
        public fun get(path: List<String>): Int

        /** Stores `(path, ordinal)`; returns `true` if full. */
        public fun put(path: List<String>, ordinal: Int): Boolean

        /** Clears all cached entries. */
        public fun clear()

        override fun close(): Unit = clear()
    }

    /** Simple bounded LRU [WriterCache], matching [defaultTaxonomyWriterCache]. */
    public class LruWriterCache(public val maxSize: Int = 4000) : WriterCache {
        private val map = LinkedHashMap<List<String>, Int>()

        override fun get(path: List<String>): Int = map[path] ?: -1

        override fun put(path: List<String>, ordinal: Int): Boolean {
            if (maxSize <= 0) return true
            if (map.size >= maxSize && path !in map) {
                val oldest = map.keys.firstOrNull()
                if (oldest != null) map.remove(oldest)
            }
            map[path] = ordinal
            return map.size >= maxSize
        }

        override fun clear() {
            map.clear()
        }
    }

    private val writer: Lucene10IndexWriter
    private val cache: WriterCache = defaultTaxonomyWriterCache()
    private var cacheMissesUntilFill: Int = 11
    private val pathToOrdinal = HashMap<List<String>, Int>()
    private val parents = ArrayList<Int>()
    private val paths = ArrayList<List<String>>()
    private var indexEpoch: Long
    private var closed: Boolean = false
    private var liveCommitData: Map<String, String> = emptyMap()

    /** Monotonic change counter incremented on category additions and taxonomy replacements. */
    internal var changeVersion: Long = 0L
        private set

    /** Current number of categories registered in this taxonomy (including root ordinal `0`). */
    override val size: Int get() = parents.size

    /** Current taxonomy epoch incremented whenever [replaceTaxonomy] or [deleteAll] recreates the taxonomy. */
    public val taxonomyEpoch: Long get() = indexEpoch

    init {
        val hasExisting = directory.listAll().any { it.startsWith("segments_") }
        var loadedEpoch = 1L
        if (hasExisting) {
            Lucene10IndexReader.open(directory).use { existing ->
                val epochStr = existing.commit.userData[TaxonomyConstants.INDEX_EPOCH]
                if (epochStr != null) {
                    loadedEpoch = epochStr.toLongOrNull(16) ?: 1L
                }
                loadFromReader(existing)
            }
        }
        indexEpoch = loadedEpoch

        // Prevent merges from coalescing non-adjacent segments and scrambling ordinal doc IDs.
        writer = Lucene10IndexWriter(
            dir = directory,
            config = Lucene10IndexWriterConfig(
                segmentsPerTier = Int.MAX_VALUE / 2,
                maxMergeAtOnce = Int.MAX_VALUE / 2,
            ),
        )

        if (size == 0) {
            addCategoryInternal(emptyList(), enrich = false)
        }
    }

    private fun loadFromReader(existing: Lucene10IndexReader) {
        parents.clear()
        paths.clear()
        pathToOrdinal.clear()
        val totalDocs = existing.segments.sumOf { it.maxDoc }
        val existingParents = IntArray(totalDocs) { TaxonomyConstants.INVALID_ORDINAL }
        val existingPaths = Array<List<String>>(totalDocs) { emptyList() }
        var base = 0
        for (seg in existing.segments) {
            val parentDv = seg.docValues(TaxonomyConstants.PARENT_ORDINAL_FIELD) as? DocValuesField.Numeric
            if (parentDv != null) {
                for ((i, doc) in parentDv.docs.withIndex()) {
                    existingParents[base + doc] = parentDv.values[i].toInt()
                }
            }
            val pathDv = seg.docValues(TaxonomyConstants.FULL_PATH_FIELD) as? DocValuesField.Binary
            if (pathDv != null) {
                for ((i, doc) in pathDv.docs.withIndex()) {
                    val raw = pathDv.values[i].decodeToString()
                    existingPaths[base + doc] =
                        if (raw.isEmpty()) emptyList() else SortedSetFacetCounts.stringToPath(raw)
                }
            }
            base += seg.maxDoc
        }
        for (ord in 0 until totalDocs) {
            val p = existingPaths[ord]
            parents.add(if (ord == 0) TaxonomyConstants.INVALID_ORDINAL else existingParents[ord])
            paths.add(p)
            pathToOrdinal[p] = ord
        }
    }

    /** Throws [IllegalStateException] if this taxonomy writer has already been closed. */
    protected fun ensureOpen() {
        check(!closed) { "The taxonomy writer has already been closed" }
    }

    /**
     * Subclasses may override to append extra [IndexableField]s to each newly indexed category
     * document before it is written, matching Lucene's `DirectoryTaxonomyWriter.enrichOrdinalDocument`.
     */
    protected open fun enrichOrdinalDocument(
        fields: MutableList<IndexableField>,
        categoryPath: List<String>,
    ) {}

    /**
     * Removes all category documents and in-memory mappings and advances [taxonomyEpoch].
     */
    protected fun deleteAll() {
        ensureOpen()
        writer.deleteAll()
        parents.clear()
        paths.clear()
        pathToOrdinal.clear()
        indexEpoch++
        changeVersion++
    }

    /**
     * Adds [dim] and [path] (along with any missing ancestors) and returns the assigned ordinal.
     */
    public fun addCategory(dim: String, vararg path: String): Int =
        addCategory(buildList(1 + path.size) {
            add(dim)
            addAll(path)
        })

    /**
     * Adds [path] (along with any missing ancestors) and returns its sequential ordinal ID.
     */
    override fun addCategory(categoryPath: List<String>): Int {
        ensureOpen()
        return addCategoryInternal(categoryPath, enrich = true)
    }

    private fun addCategoryInternal(path: List<String>, enrich: Boolean): Int {
        pathToOrdinal[path]?.let { return it }

        val parentOrd =
            if (path.isEmpty()) {
                TaxonomyConstants.INVALID_ORDINAL
            } else {
                addCategoryInternal(path.subList(0, path.size - 1), enrich = enrich)
            }

        val encoded = if (path.isEmpty()) "" else SortedSetFacetCounts.pathToString(path)
        val fields = arrayListOf<IndexableField>(
            IndexableField.DocValue.numeric(TaxonomyConstants.PARENT_ORDINAL_FIELD, parentOrd.toLong()),
            IndexableField.DocValue.binary(TaxonomyConstants.FULL_PATH_FIELD, encoded.encodeToByteArray()),
            IndexableField.Indexed.keyword(TaxonomyConstants.FULL_PATH_FIELD, encoded),
        )
        if (enrich) {
            enrichOrdinalDocument(fields, path)
        }
        writer.addDocument(Lucene10Document(fields))

        val ord = parents.size
        parents.add(parentOrd)
        paths.add(path.toList())
        pathToOrdinal[path.toList()] = ord
        changeVersion++
        return ord
    }

    /**
     * Adds every category from [srcTaxoDir] into this taxonomy and records the mapping from source
     * ordinals to destination ordinals in [map], matching Lucene's `DirectoryTaxonomyWriter.addTaxonomy`.
     */
    public fun addTaxonomy(srcTaxoDir: Directory, map: OrdinalMap) {
        Lucene10IndexReader.open(srcTaxoDir).use { reader ->
            val totalSize = reader.segments.sumOf { it.maxDoc }
            map.setSize(totalSize)
            var base = 0
            for (seg in reader.segments) {
                val fullInfo = seg.fieldInfos[TaxonomyConstants.FULL_PATH_FIELD]
                val segTerms = seg.terms
                if (fullInfo != null && segTerms != null) {
                    for ((termBytes, postings) in segTerms.allTerms(fullInfo)) {
                        val raw = termBytes.decodeToString()
                        val path = if (raw.isEmpty()) emptyList() else SortedSetFacetCounts.stringToPath(raw)
                        val newOrd = addCategory(path)
                        for (origDoc in postings.docs) {
                            map.addMapping(base + origDoc, newOrd)
                        }
                    }
                } else {
                    val pathDv = seg.docValues(TaxonomyConstants.FULL_PATH_FIELD) as? DocValuesField.Binary
                    if (pathDv != null) {
                        val order = pathDv.docs.indices.sortedWith { a, b ->
                            TrieWriter.compareUnsigned(pathDv.values[a], pathDv.values[b])
                        }
                        for (i in order) {
                            val raw = pathDv.values[i].decodeToString()
                            val path = if (raw.isEmpty()) emptyList() else SortedSetFacetCounts.stringToPath(raw)
                            val newOrd = addCategory(path)
                            map.addMapping(base + pathDv.docs[i], newOrd)
                        }
                    }
                }
                base += seg.maxDoc
            }
            map.addDone()
        }
    }

    /**
     * Replaces the contents of this taxonomy with [srcTaxoDir] and increments [taxonomyEpoch],
     * matching Lucene's `DirectoryTaxonomyWriter.replaceTaxonomy`.
     */
    public fun replaceTaxonomy(srcTaxoDir: Directory) {
        ensureOpen()
        writer.deleteAll()
        writer.addIndexes(srcTaxoDir)
        writer.openReader().use { refreshed ->
            loadFromReader(refreshed)
        }
        if (size == 0) {
            addCategoryInternal(emptyList(), enrich = false)
        }
        indexEpoch++
        changeVersion++
    }

    /** Opens a near-real-time [DirectoryTaxonomyReader] reflecting uncommitted categories. */
    public fun openReader(): DirectoryTaxonomyReader {
        ensureOpen()
        return DirectoryTaxonomyReader.fromIndexReader(
            indexReader = writer.openReader(),
            epoch = indexEpoch,
            sourceWriter = this,
            openedWriterVersion = changeVersion,
        )
    }

    /** Returns the parent ordinal of [ordinal]. */
    override fun getParent(ordinal: Int): Int {
        ensureOpen()
        require(ordinal in parents.indices) {
            "ordinal out of bounds: $ordinal (size=$size)"
        }
        return parents[ordinal]
    }

    /** Sets custom user commit metadata persisted alongside [TaxonomyConstants.INDEX_EPOCH]. */
    override fun setLiveCommitData(commitUserData: Map<String, String>) {
        ensureOpen()
        liveCommitData = commitUserData.toMap()
    }

    /** Returns the custom user commit metadata configured via [setLiveCommitData]. */
    override fun getLiveCommitData(): Map<String, String> = liveCommitData

    /** Flushes buffered taxonomy documents ahead of [commit]. */
    override fun prepareCommit(): Long {
        ensureOpen()
        writer.flush()
        return changeVersion
    }

    /** Commits pending category documents and writes [TaxonomyConstants.INDEX_EPOCH]. */
    override fun commit(): Long {
        ensureOpen()
        val commitData = LinkedHashMap(liveCommitData)
        commitData[TaxonomyConstants.INDEX_EPOCH] = indexEpoch.toString(16)
        return writer.commit(commitData)
    }

    /** Discards uncommitted changes and closes the underlying writer. */
    override fun rollback() {
        closed = true
        writer.rollback()
    }

    /** Returns the [WriterCache] used by this taxonomy writer. */
    public fun getCache(): WriterCache = cache

    /** Sets how many cache misses occur before lazily populating the writer cache. */
    public fun setCacheMissesUntilFill(i: Int) {
        ensureOpen()
        require(i >= 0) { "cacheMissesUntilFill must be >= 0 (got: $i)" }
        cacheMissesUntilFill = i
    }

    override fun close() {
        if (!closed) {
            closed = true
            cache.close()
            writer.close()
        }
    }

    public companion object {
        /** Returns the default [WriterCache] used when constructing a [DirectoryTaxonomyWriter]. */
        public fun defaultTaxonomyWriterCache(): WriterCache = LruWriterCache(4000)
    }
}

/**
 * Counts taxonomy-indexed facets from sorted-numeric ordinal doc values in [reader] against a
 * sidecar [taxoReader], matching Apache Lucene's `FastTaxonomyFacetCounts`.
 */
public class FastTaxonomyFacetCounts(
    reader: Lucene10IndexReader,
    private val taxoReader: DirectoryTaxonomyReader,
    private val config: TaxonomyFacetsConfig = TaxonomyFacetsConfig(),
    matchingDocs: Collection<Int>? = null,
    private val indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
) {
    private val counts = IntArray(taxoReader.size)
    private val parents = taxoReader.parents()
    private val children = taxoReader.children()
    private val siblings = taxoReader.siblings()
    private var initialized: Boolean = false

    init {
        val wanted = matchingDocs?.toHashSet()
        var base = 0
        for (seg in reader.segments) {
            val dv = seg.docValues(indexFieldName)
            when (dv) {
                is DocValuesField.SortedNumeric -> {
                    for ((i, doc) in dv.docs.withIndex()) {
                        if (seg.liveDocs?.isLive(doc) == false) continue
                        if (wanted != null && (base + doc) !in wanted) continue
                        initialized = true
                        for (ord in dv.values[i]) {
                            val idx = ord.toInt()
                            if (idx in counts.indices) {
                                counts[idx]++
                            }
                        }
                    }
                }
                is DocValuesField.Numeric -> {
                    for ((i, doc) in dv.docs.withIndex()) {
                        if (seg.liveDocs?.isLive(doc) == false) continue
                        if (wanted != null && (base + doc) !in wanted) continue
                        initialized = true
                        val idx = dv.values[i].toInt()
                        if (idx in counts.indices) {
                            counts[idx]++
                        }
                    }
                }
                else -> Unit
            }
            base += seg.maxDoc
        }

        rollup()
    }

    private fun rollup() {
        if (!initialized) return
        for ((dim, ft) in config.dimConfigs()) {
            if (ft.hierarchical && !ft.multiValued) {
                val dimRootOrd = taxoReader.getOrdinal(dim)
                if (dimRootOrd > TaxonomyConstants.ROOT_ORDINAL) {
                    counts[dimRootOrd] += rollupSubtree(children[dimRootOrd])
                }
            }
        }
    }

    private fun rollupSubtree(startOrd: Int): Int {
        var ord = startOrd
        var aggregated = 0
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            counts[ord] += rollupSubtree(children[ord])
            aggregated += counts[ord]
            ord = siblings[ord]
        }
        return aggregated
    }

    private fun verifyDim(dim: String): TaxonomyFacetsConfig.DimConfig {
        val dimCfg = config.getDimConfig(dim)
        if (config.isDimConfigured(dim) && dimCfg.indexFieldName != indexFieldName) {
            throw IllegalArgumentException(
                "dimension \"$dim\" cannot be found in field \"$indexFieldName\", since it was " +
                    "configured to be indexed into field \"${dimCfg.indexFieldName}\"",
            )
        }
        return dimCfg
    }

    /**
     * Returns up to [topN] highest-count immediate children of [dim] (and optional [path]), with
     * ties broken by smallest taxonomy ordinal, or `null` if absent.
     */
    public fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        val dimConfig = verifyDim(dim)
        val dimOrd = taxoReader.getOrdinal(dim, *path)
        if (dimOrd == TaxonomyConstants.INVALID_ORDINAL || !initialized) {
            return null
        }

        val childList = ArrayList<Pair<Int, Int>>()
        var aggregated = 0
        var ord = children[dimOrd]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            val c = counts[ord]
            if (c > 0) {
                aggregated += c
                childList.add(ord to c)
            }
            ord = siblings[ord]
        }
        if (childList.isEmpty()) {
            return null
        }

        val dimValue =
            if (dimConfig.multiValued) {
                if (dimConfig.requireDimCount) counts[dimOrd] else -1
            } else {
                aggregated
            }

        childList.sortWith(compareByDescending<Pair<Int, Int>> { it.second }.thenBy { it.first })
        val top = childList.take(topN)
        val childCompIdx = path.size + 1
        val labelValues = top.map { (childOrd, c) ->
            val label = taxoReader.getPath(childOrd)!![childCompIdx]
            LabelAndValue(label, c)
        }
        return FacetResult(
            dim = dim,
            value = dimValue,
            childCount = childList.size,
            labelValues = labelValues,
            path = path.toList(),
        )
    }

    /**
     * Returns all non-zero immediate children of [dim] (and optional [path]) in taxonomy
     * child/sibling order, or `null` if absent.
     */
    public fun allChildren(dim: String, vararg path: String): FacetResult? {
        val dimConfig = verifyDim(dim)
        val dimOrd = taxoReader.getOrdinal(dim, *path)
        if (dimOrd == TaxonomyConstants.INVALID_ORDINAL || !initialized) {
            return null
        }

        val labelValues = ArrayList<LabelAndValue>()
        var aggregated = 0
        val childCompIdx = path.size + 1
        var ord = children[dimOrd]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            val c = counts[ord]
            if (c > 0) {
                aggregated += c
                val label = taxoReader.getPath(ord)!![childCompIdx]
                labelValues.add(LabelAndValue(label, c))
            }
            ord = siblings[ord]
        }
        if (labelValues.isEmpty()) {
            return null
        }

        val dimValue =
            if (dimConfig.multiValued) {
                if (dimConfig.requireDimCount) counts[dimOrd] else -1
            } else {
                aggregated
            }

        return FacetResult(
            dim = dim,
            value = dimValue,
            childCount = labelValues.size,
            labelValues = labelValues,
            path = path.toList(),
        )
    }

    /**
     * Returns the count for an exact [dim] and [path], `-1` if not indexed, or `0` if uninitialized.
     */
    public fun specificValue(dim: String, vararg path: String): Int {
        val dimConfig = verifyDim(dim)
        if (path.isEmpty()) {
            if (!(dimConfig.hierarchical && !dimConfig.multiValued) &&
                !(dimConfig.requireDimCount && dimConfig.multiValued)
            ) {
                throw IllegalArgumentException(
                    "cannot return dimension-level value alone; use topChildren instead",
                )
            }
        }
        val ord = taxoReader.getOrdinal(dim, *path)
        if (ord < 0) return -1
        return if (initialized) counts[ord] else 0
    }

    /**
     * Returns [topChildren] for every dimension associated with [indexFieldName] that has matches,
     * sorted by descending count with dimension name tie-breaking.
     */
    public fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!initialized || children.isEmpty()) return emptyList()

        val results = ArrayList<FacetResult>()
        var ord = children[TaxonomyConstants.ROOT_ORDINAL]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            val dim = taxoReader.getPath(ord)?.firstOrNull()
            if (dim != null && config.getDimConfig(dim).indexFieldName == indexFieldName) {
                topChildren(topN, dim)?.let { results.add(it) }
            }
            ord = siblings[ord]
        }
        results.sortWith(compareByDescending<FacetResult> { it.value }.thenBy { it.dim })
        return results
    }

    /** Returns up to [dimsTopN] highest-count dimensions with up to [topNChildren] children each. */
    public fun getTopDims(dimsTopN: Int, topNChildren: Int): List<FacetResult> {
        require(dimsTopN > 0 && topNChildren > 0) { "dimsTopN and topNChildren must be > 0" }
        return allDims(topNChildren).take(dimsTopN)
    }

    /** Whether child ordinals are available for subtree traversal. */
    public fun childrenLoaded(): Boolean = true

    /** Whether sibling ordinals are available for subtree traversal. */
    public fun siblingsLoaded(): Boolean = true
}
