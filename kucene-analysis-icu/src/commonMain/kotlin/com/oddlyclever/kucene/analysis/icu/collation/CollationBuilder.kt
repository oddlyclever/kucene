package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.Normalizer2Data
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

/** Compiles collation rules into a tailoring over a base, ported from ICU4J 77.1's `CollationBuilder`. */
internal class CollationBuilder(private val base: CollationTailoring, private val importer: CollationRuleParser.Importer?) :
    CollationRuleParser.Sink() {
    private val baseData: CollationData = base.data
    private val rootElements = CollationRootElements(baseData.rootElements ?: throw UnsupportedOperationException("missing root elements data, tailoring not supported"))
    private var variableTop = 0L
    private var dataBuilder = CollationDataBuilder().also { it.initForTailoring(baseData) }
    private val optimizeSet = CodePointSet()
    private val ces = LongArray(Collation.MAX_EXPANSION_LENGTH)
    private var cesLength = 0
    private val rootPrimaryIndexes = IntList()
    private val nodes = LongList()

    /**
     * Parses [ruleString] and builds the tailoring.
     *
     * @throws CollationRuleParseException for invalid rules.
     * @throws UnsupportedOperationException for rules ICU does not support.
     */
    fun parseAndBuild(ruleString: String): CollationTailoring {
        val tailoring = CollationTailoring(base.settings)
        val parser = CollationRuleParser(baseData)
        variableTop = base.settings.variableTop
        parser.setSink(this)
        parser.setImporter(importer)
        val ownedSettings = tailoring.settings
        parser.parse(ruleString, ownedSettings)
        if (dataBuilder.hasMappings()) {
            makeTailoredCEs()
            closeOverComposites()
            finalizeCEs()
            optimizeSet.add(0, 0x7f)
            optimizeSet.add(0xc0, 0xff)
            optimizeSet.remove(Hangul.HANGUL_BASE, Hangul.HANGUL_END)
            dataBuilder.optimize(optimizeSet)
            val owned = tailoring.ensureOwnedData()
            dataBuilder.build(owned)
        } else {
            tailoring.data = baseData
        }
        tailoring.rules = ruleString
        tailoring.version = base.version
        return tailoring
    }

    override fun addReset(strength: Int, str: CharSequence) {
        var strengthVar = strength
        if (str[0] == CollationRuleParser.POS_LEAD) {
            ces[0] = getSpecialResetPosition(str)
            cesLength = 1
        } else {
            val nfdString = CollationNorm.nfd(str)
            cesLength = dataBuilder.getCEs(nfdString, ces, 0)
            if (cesLength > Collation.MAX_EXPANSION_LENGTH) {
                throw IllegalArgumentException("reset position maps to too many collation elements (more than 31)")
            }
        }
        if (strengthVar == Collator.IDENTICAL) return
        var index = findOrInsertNodeForCEs(strengthVar)
        var node = nodes[index]
        while (strengthFromNode(node) > strengthVar) {
            index = previousIndexFromNode(node)
            node = nodes[index]
        }
        if (strengthFromNode(node) == strengthVar && isTailoredNode(node)) {
            index = previousIndexFromNode(node)
        } else if (strengthVar == Collator.PRIMARY) {
            var p = weight32FromNode(node)
            if (p == 0L) throw UnsupportedOperationException("reset primary-before ignorable not possible")
            if (p <= rootElements.getFirstPrimary()) throw UnsupportedOperationException("reset primary-before first non-ignorable not supported")
            if (p == Collation.FIRST_TRAILING_PRIMARY) throw UnsupportedOperationException("reset primary-before [first trailing] not supported")
            p = rootElements.getPrimaryBefore(p, baseData.isCompressiblePrimary(p))
            index = findOrInsertNodeForPrimary(p)
            while (true) {
                node = nodes[index]
                val nextIndex = nextIndexFromNode(node)
                if (nextIndex == 0) break
                index = nextIndex
            }
        } else {
            index = findCommonNode(index, Collator.SECONDARY)
            if (strengthVar >= Collator.TERTIARY) index = findCommonNode(index, Collator.TERTIARY)
            node = nodes[index]
            if (strengthFromNode(node) == strengthVar) {
                var weight16 = weight16FromNode(node)
                if (weight16 == 0) {
                    throw UnsupportedOperationException(
                        if (strengthVar == Collator.SECONDARY) "reset secondary-before secondary ignorable not possible" else "reset tertiary-before completely ignorable not possible",
                    )
                }
                weight16 = getWeight16Before(index, node, strengthVar)
                val previousWeight16: Int
                val previousIndex = previousIndexFromNode(node)
                var i = previousIndex
                while (true) {
                    node = nodes[i]
                    val previousStrength = strengthFromNode(node)
                    if (previousStrength < strengthVar) {
                        previousWeight16 = Collation.COMMON_WEIGHT16
                        break
                    } else if (previousStrength == strengthVar && !isTailoredNode(node)) {
                        previousWeight16 = weight16FromNode(node)
                        break
                    }
                    i = previousIndexFromNode(node)
                }
                if (previousWeight16 == weight16) {
                    index = previousIndex
                } else {
                    node = nodeFromWeight16(weight16) or nodeFromStrength(strengthVar)
                    index = insertNodeBetween(previousIndex, index, node)
                }
            } else {
                val weight16 = getWeight16Before(index, node, strengthVar)
                index = findOrInsertWeakNode(index, weight16, strengthVar)
            }
            strengthVar = ceStrength(ces[cesLength - 1])
        }
        ces[cesLength - 1] = tempCEFromIndexAndStrength(index, strengthVar)
    }

    private fun getWeight16Before(indexIn: Int, nodeIn: Long, level: Int): Int {
        var index = indexIn
        var node = nodeIn
        val t = if (strengthFromNode(node) == Collator.TERTIARY) weight16FromNode(node) else Collation.COMMON_WEIGHT16
        while (strengthFromNode(node) > Collator.SECONDARY) {
            index = previousIndexFromNode(node)
            node = nodes[index]
        }
        if (isTailoredNode(node)) return Collation.BEFORE_WEIGHT16
        val s = if (strengthFromNode(node) == Collator.SECONDARY) weight16FromNode(node) else Collation.COMMON_WEIGHT16
        while (strengthFromNode(node) > Collator.PRIMARY) {
            index = previousIndexFromNode(node)
            node = nodes[index]
        }
        if (isTailoredNode(node)) return Collation.BEFORE_WEIGHT16
        val p = weight32FromNode(node)
        return if (level == Collator.SECONDARY) rootElements.getSecondaryBefore(p, s) else rootElements.getTertiaryBefore(p, s, t)
    }

    private fun getSpecialResetPosition(str: CharSequence): Long {
        var ce: Long
        var strength = Collator.PRIMARY
        var isBoundary = false
        val pos = str[1].code - CollationRuleParser.POS_BASE
        when (pos) {
            CollationRuleParser.FIRST_TERTIARY_IGNORABLE -> return 0
            CollationRuleParser.LAST_TERTIARY_IGNORABLE -> return 0
            CollationRuleParser.FIRST_SECONDARY_IGNORABLE -> {
                var index = findOrInsertNodeForRootCE(0, Collator.TERTIARY)
                var node = nodes[index]
                index = nextIndexFromNode(node)
                if (index != 0) {
                    node = nodes[index]
                    if (isTailoredNode(node) && strengthFromNode(node) == Collator.TERTIARY) {
                        return tempCEFromIndexAndStrength(index, Collator.TERTIARY)
                    }
                }
                return rootElements.getFirstTertiaryCE()
            }
            CollationRuleParser.LAST_SECONDARY_IGNORABLE -> {
                ce = rootElements.getLastTertiaryCE()
                strength = Collator.TERTIARY
            }
            CollationRuleParser.FIRST_PRIMARY_IGNORABLE -> {
                var index = findOrInsertNodeForRootCE(0, Collator.SECONDARY)
                var node = nodes[index]
                while (nextIndexFromNode(node).also { index = it } != 0) {
                    node = nodes[index]
                    strength = strengthFromNode(node)
                    if (strength < Collator.SECONDARY) break
                    if (strength == Collator.SECONDARY) {
                        if (isTailoredNode(node)) {
                            if (nodeHasBefore3(node)) index = nextIndexFromNode(nodes[nextIndexFromNode(node)])
                            return tempCEFromIndexAndStrength(index, Collator.SECONDARY)
                        } else {
                            break
                        }
                    }
                }
                ce = rootElements.getFirstSecondaryCE()
                strength = Collator.SECONDARY
            }
            CollationRuleParser.LAST_PRIMARY_IGNORABLE -> {
                ce = rootElements.getLastSecondaryCE()
                strength = Collator.SECONDARY
            }
            CollationRuleParser.FIRST_VARIABLE -> {
                ce = rootElements.getFirstPrimaryCE()
                isBoundary = true
            }
            CollationRuleParser.LAST_VARIABLE -> ce = rootElements.lastCEWithPrimaryBefore(variableTop + 1)
            CollationRuleParser.FIRST_REGULAR -> {
                ce = rootElements.firstCEWithPrimaryAtLeast(variableTop + 1)
                isBoundary = true
            }
            CollationRuleParser.LAST_REGULAR -> ce = rootElements.firstCEWithPrimaryAtLeast(baseData.getFirstPrimaryForGroup(UScript.HAN))
            CollationRuleParser.FIRST_IMPLICIT -> ce = baseData.getSingleCE(0x4e00)
            CollationRuleParser.LAST_IMPLICIT -> throw UnsupportedOperationException("reset to [last implicit] not supported")
            CollationRuleParser.FIRST_TRAILING -> {
                ce = Collation.makeCE(Collation.FIRST_TRAILING_PRIMARY)
                isBoundary = true
            }
            CollationRuleParser.LAST_TRAILING -> throw IllegalArgumentException("LDML forbids tailoring to U+FFFF")
            else -> return 0
        }
        var index = findOrInsertNodeForRootCE(ce, strength)
        var node = nodes[index]
        if ((pos and 1) == 0) {
            if (!nodeHasAnyBefore(node) && isBoundary) {
                index = nextIndexFromNode(node)
                if (index != 0) {
                    node = nodes[index]
                    ce = tempCEFromIndexAndStrength(index, strength)
                } else {
                    var p = ce ushr 32
                    val pIndex = rootElements.findPrimary(p)
                    val isCompressible = baseData.isCompressiblePrimary(p)
                    p = rootElements.getPrimaryAfter(p, pIndex, isCompressible)
                    ce = Collation.makeCE(p)
                    index = findOrInsertNodeForRootCE(ce, Collator.PRIMARY)
                    node = nodes[index]
                }
            }
            if (nodeHasAnyBefore(node)) {
                if (nodeHasBefore2(node)) {
                    index = nextIndexFromNode(nodes[nextIndexFromNode(node)])
                    node = nodes[index]
                }
                if (nodeHasBefore3(node)) index = nextIndexFromNode(nodes[nextIndexFromNode(node)])
                ce = tempCEFromIndexAndStrength(index, strength)
            }
        } else {
            while (true) {
                val nextIndex = nextIndexFromNode(node)
                if (nextIndex == 0) break
                val nextNode = nodes[nextIndex]
                if (strengthFromNode(nextNode) < strength) break
                index = nextIndex
                node = nextNode
            }
            if (isTailoredNode(node)) ce = tempCEFromIndexAndStrength(index, strength)
        }
        return ce
    }

    override fun addRelation(strength: Int, prefix: CharSequence, str: CharSequence, extension: CharSequence) {
        val nfdPrefix = if (prefix.isEmpty()) "" else CollationNorm.nfd(prefix)
        val nfdString = CollationNorm.nfd(str)
        val nfdLength = nfdString.length
        if (nfdLength >= 2) {
            var c = nfdString[0].code
            if (Hangul.isJamoL(c) || Hangul.isJamoV(c)) throw UnsupportedOperationException("contractions starting with conjoining Jamo L or V not supported")
            c = nfdString[nfdLength - 1].code
            if (Hangul.isJamoL(c) || (Hangul.isJamoV(c) && Hangul.isJamoL(nfdString[nfdLength - 2].code))) {
                throw UnsupportedOperationException("contractions ending with conjoining Jamo L or L+V not supported")
            }
        }
        if (strength != Collator.IDENTICAL) {
            var index = findOrInsertNodeForCEs(strength)
            val ce = ces[cesLength - 1]
            if (strength == Collator.PRIMARY && !isTempCE(ce) && (ce ushr 32) == 0L) throw UnsupportedOperationException("tailoring primary after ignorables not supported")
            if (strength == Collator.QUATERNARY && ce == 0L) throw UnsupportedOperationException("tailoring quaternary after tertiary ignorables not supported")
            index = insertTailoredNodeAfter(index, strength)
            var tempStrength = ceStrength(ce)
            if (strength < tempStrength) tempStrength = strength
            ces[cesLength - 1] = tempCEFromIndexAndStrength(index, tempStrength)
        }
        setCaseBits(nfdString)
        val cesLengthBeforeExtension = cesLength
        if (extension.isNotEmpty()) {
            val nfdExtension = CollationNorm.nfd(extension)
            cesLength = dataBuilder.getCEs(nfdExtension, ces, cesLength)
            if (cesLength > Collation.MAX_EXPANSION_LENGTH) throw IllegalArgumentException("extension string adds too many collation elements (more than 31 total)")
        }
        var ce32 = Collation.UNASSIGNED_CE32
        if ((nfdPrefix != prefix.toString() || nfdString != str.toString()) && !ignorePrefix(prefix) && !ignoreString(str)) {
            ce32 = addIfDifferent(prefix, str, ces, cesLength, ce32)
        }
        addWithClosure(nfdPrefix, nfdString, ces, cesLength, ce32)
        cesLength = cesLengthBeforeExtension
    }

    private fun findOrInsertNodeForCEs(strength: Int): Int {
        var ce: Long
        while (true) {
            if (cesLength == 0) {
                ces[0] = 0
                ce = 0
                cesLength = 1
                break
            } else {
                ce = ces[cesLength - 1]
            }
            if (ceStrength(ce) <= strength) break
            --cesLength
        }
        if (isTempCE(ce)) return indexFromTempCE(ce)
        if ((ce ushr 56).toInt() == Collation.UNASSIGNED_IMPLICIT_BYTE) throw UnsupportedOperationException("tailoring relative to an unassigned code point not supported")
        return findOrInsertNodeForRootCE(ce, strength)
    }

    private fun findOrInsertNodeForRootCE(ce: Long, strength: Int): Int {
        var index = findOrInsertNodeForPrimary(ce ushr 32)
        if (strength >= Collator.SECONDARY) {
            val lower32 = ce.toInt()
            index = findOrInsertWeakNode(index, lower32 ushr 16, Collator.SECONDARY)
            if (strength >= Collator.TERTIARY) index = findOrInsertWeakNode(index, lower32 and Collation.ONLY_TERTIARY_MASK, Collator.TERTIARY)
        }
        return index
    }

    private fun binarySearchForRootPrimaryNode(p: Long): Int {
        val length = rootPrimaryIndexes.size
        if (length == 0) return 0.inv()
        var start = 0
        var limit = length
        while (true) {
            val i = ((start.toLong() + limit.toLong()) / 2).toInt()
            val nodePrimary = nodes[rootPrimaryIndexes[i]] ushr 32
            if (p == nodePrimary) {
                return i
            } else if (p < nodePrimary) {
                if (i == start) return start.inv()
                limit = i
            } else {
                if (i == start) return (start + 1).inv()
                start = i
            }
        }
    }

    private fun findOrInsertNodeForPrimary(p: Long): Int {
        val rootIndex = binarySearchForRootPrimaryNode(p)
        if (rootIndex >= 0) return rootPrimaryIndexes[rootIndex]
        val index = nodes.size
        nodes.add(nodeFromWeight32(p))
        rootPrimaryIndexes.insert(rootIndex.inv(), index)
        return index
    }

    private fun findOrInsertWeakNode(indexIn: Int, weight16: Int, level: Int): Int {
        var index = indexIn
        if (weight16 == Collation.COMMON_WEIGHT16) return findCommonNode(index, level)
        var node = nodes[index]
        if (weight16 != 0 && weight16 < Collation.COMMON_WEIGHT16) {
            val hasThisLevelBefore = if (level == Collator.SECONDARY) HAS_BEFORE2 else HAS_BEFORE3
            if ((node and hasThisLevelBefore.toLong()) == 0L) {
                var commonNode = nodeFromWeight16(Collation.COMMON_WEIGHT16) or nodeFromStrength(level)
                if (level == Collator.SECONDARY) {
                    commonNode = commonNode or (node and HAS_BEFORE3.toLong())
                    node = node and HAS_BEFORE3.toLong().inv()
                }
                nodes[index] = node or hasThisLevelBefore.toLong()
                val nextIndex = nextIndexFromNode(node)
                node = nodeFromWeight16(weight16) or nodeFromStrength(level)
                index = insertNodeBetween(index, nextIndex, node)
                insertNodeBetween(index, nextIndex, commonNode)
                return index
            }
        }
        var nextIndex: Int
        while (nextIndexFromNode(node).also { nextIndex = it } != 0) {
            node = nodes[nextIndex]
            val nextStrength = strengthFromNode(node)
            if (nextStrength <= level) {
                if (nextStrength < level) break
                if (!isTailoredNode(node)) {
                    val nextWeight16 = weight16FromNode(node)
                    if (nextWeight16 == weight16) return nextIndex
                    if (nextWeight16 > weight16) break
                }
            }
            index = nextIndex
        }
        node = nodeFromWeight16(weight16) or nodeFromStrength(level)
        return insertNodeBetween(index, nextIndex, node)
    }

    private fun insertTailoredNodeAfter(indexIn: Int, strength: Int): Int {
        var index = indexIn
        if (strength >= Collator.SECONDARY) {
            index = findCommonNode(index, Collator.SECONDARY)
            if (strength >= Collator.TERTIARY) index = findCommonNode(index, Collator.TERTIARY)
        }
        var node = nodes[index]
        var nextIndex: Int
        while (nextIndexFromNode(node).also { nextIndex = it } != 0) {
            node = nodes[nextIndex]
            if (strengthFromNode(node) <= strength) break
            index = nextIndex
        }
        node = IS_TAILORED.toLong() or nodeFromStrength(strength)
        return insertNodeBetween(index, nextIndex, node)
    }

    private fun insertNodeBetween(index: Int, nextIndex: Int, nodeIn: Long): Int {
        val newIndex = nodes.size
        val node = nodeIn or nodeFromPreviousIndex(index) or nodeFromNextIndex(nextIndex)
        nodes.add(node)
        nodes[index] = changeNodeNextIndex(nodes[index], newIndex)
        if (nextIndex != 0) nodes[nextIndex] = changeNodePreviousIndex(nodes[nextIndex], newIndex)
        return newIndex
    }

    private fun findCommonNode(indexIn: Int, strength: Int): Int {
        var index = indexIn
        var node = nodes[index]
        if (strengthFromNode(node) >= strength) return index
        if (if (strength == Collator.SECONDARY) !nodeHasBefore2(node) else !nodeHasBefore3(node)) return index
        index = nextIndexFromNode(node)
        node = nodes[index]
        do {
            index = nextIndexFromNode(node)
            node = nodes[index]
        } while (isTailoredNode(node) || strengthFromNode(node) > strength || weight16FromNode(node) < Collation.COMMON_WEIGHT16)
        return index
    }

    private fun setCaseBits(nfdString: CharSequence) {
        var numTailoredPrimaries = 0
        for (i in 0 until cesLength) if (ceStrength(ces[i]) == Collator.PRIMARY) ++numTailoredPrimaries
        var cases = 0L
        if (numTailoredPrimaries > 0) {
            val baseCEs = UTF16CollationIterator(baseData, false, nfdString, 0)
            val baseCEsLength = baseCEs.fetchCEs() - 1
            var lastCase = 0
            var numBasePrimaries = 0
            for (i in 0 until baseCEsLength) {
                val ce = baseCEs.getCE(i)
                if ((ce ushr 32) != 0L) {
                    ++numBasePrimaries
                    val c = (ce.toInt() shr 14) and 3
                    if (numBasePrimaries < numTailoredPrimaries) {
                        cases = cases or (c.toLong() shl ((numBasePrimaries - 1) * 2))
                    } else if (numBasePrimaries == numTailoredPrimaries) {
                        lastCase = c
                    } else if (c != lastCase) {
                        lastCase = 1
                        break
                    }
                }
            }
            if (numBasePrimaries >= numTailoredPrimaries) cases = cases or (lastCase.toLong() shl ((numTailoredPrimaries - 1) * 2))
        }
        for (i in 0 until cesLength) {
            var ce = ces[i] and 0xffffffffffff3fffUL.toLong()
            val strength = ceStrength(ce)
            if (strength == Collator.PRIMARY) {
                ce = ce or ((cases and 3) shl 14)
                cases = cases ushr 2
            } else if (strength == Collator.TERTIARY) {
                ce = ce or 0x8000
            }
            ces[i] = ce
        }
    }

    override fun suppressContractions(set: UnicodeSet) {
        dataBuilder.suppressContractions(set)
    }

    override fun optimize(set: UnicodeSet) {
        val r = set.toRanges()
        var i = 0
        while (i < r.size) {
            optimizeSet.add(r[i], r[i + 1])
            i += 2
        }
    }

    private fun addWithClosure(nfdPrefix: CharSequence, nfdString: CharSequence, newCEs: LongArray, newCEsLength: Int, ce32In: Int): Int {
        var ce32 = addIfDifferent(nfdPrefix, nfdString, newCEs, newCEsLength, ce32In)
        ce32 = addOnlyClosure(nfdPrefix, nfdString, newCEs, newCEsLength, ce32)
        addTailComposites(nfdPrefix, nfdString)
        return ce32
    }

    private fun addOnlyClosure(nfdPrefix: CharSequence, nfdString: CharSequence, newCEs: LongArray, newCEsLength: Int, ce32In: Int): Int {
        var ce32 = ce32In
        var loop = 0
        if (nfdPrefix.isEmpty()) {
            val stringIter = CanonicalIterator(nfdString.toString())
            while (true) {
                val str = stringIter.next() ?: break
                if (ignoreString(str) || str == nfdString.toString()) continue
                if (loop++ > CLOSURE_LOOP_LIMIT) throw UnsupportedOperationException("Too many closure")
                ce32 = addIfDifferent("", str, newCEs, newCEsLength, ce32)
            }
        } else {
            val prefixIter = CanonicalIterator(nfdPrefix.toString())
            while (true) {
                val prefix = prefixIter.next() ?: break
                if (ignorePrefix(prefix)) continue
                val samePrefix = prefix == nfdPrefix.toString()
                val stringIter = CanonicalIterator(nfdString.toString())
                while (true) {
                    val str = stringIter.next() ?: break
                    if (ignoreString(str) || (samePrefix && str == nfdString.toString())) continue
                    if (loop++ > CLOSURE_LOOP_LIMIT) throw UnsupportedOperationException("Too many closure")
                    ce32 = addIfDifferent(prefix, str, newCEs, newCEsLength, ce32)
                }
            }
        }
        return ce32
    }

    private fun addTailComposites(nfdPrefix: CharSequence, nfdString: CharSequence) {
        var lastStarter: Int
        var indexAfterLastStarter = nfdString.length
        while (true) {
            if (indexAfterLastStarter == 0) return
            lastStarter = Normalizer2.codePointBefore(nfdString, indexAfterLastStarter)
            if (CollationNorm.combiningClass(lastStarter) == 0) break
            indexAfterLastStarter -= Normalizer2.charCount(lastStarter)
        }
        if (Hangul.isJamoL(lastStarter)) return
        val composites = CodePointSet()
        if (!CollationNorm.getCanonStartSet(lastStarter, composites)) return
        val newNFDString = StringBuilder()
        val newString = StringBuilder()
        val newCEs = LongArray(Collation.MAX_EXPANSION_LENGTH)
        composites.forEachCodePoint { composite ->
            val decomp = CollationNorm.decomposition(composite) ?: return@forEachCodePoint
            if (!mergeCompositeIntoString(nfdString, indexAfterLastStarter, composite, decomp, newNFDString, newString)) return@forEachCodePoint
            val newCEsLength = dataBuilder.getCEs(nfdPrefix, newNFDString, newCEs, 0)
            if (newCEsLength > Collation.MAX_EXPANSION_LENGTH) return@forEachCodePoint
            val ce32 = addIfDifferent(nfdPrefix, newString, newCEs, newCEsLength, Collation.UNASSIGNED_CE32)
            if (ce32 != Collation.UNASSIGNED_CE32) addOnlyClosure(nfdPrefix, newNFDString, newCEs, newCEsLength, ce32)
        }
    }

    private fun mergeCompositeIntoString(
        nfdString: CharSequence,
        indexAfterLastStarter: Int,
        composite: Int,
        decomp: CharSequence,
        newNFDString: StringBuilder,
        newString: StringBuilder,
    ): Boolean {
        val lastStarterLength = Normalizer2.charCount(Normalizer2.codePointAt(decomp, 0))
        if (lastStarterLength == decomp.length) return false
        if (equalSubSequences(nfdString, indexAfterLastStarter, decomp, lastStarterLength)) return false
        newNFDString.setLength(0)
        newNFDString.append(nfdString, 0, indexAfterLastStarter)
        newString.setLength(0)
        newString.append(nfdString, 0, indexAfterLastStarter - lastStarterLength)
        Normalizer2.appendCodePoint(newString, composite)
        var sourceIndex = indexAfterLastStarter
        var decompIndex = lastStarterLength
        var sourceChar = Collation.SENTINEL_CP
        var sourceCC = 0
        var decompCC = 0
        while (true) {
            if (sourceChar < 0) {
                if (sourceIndex >= nfdString.length) break
                sourceChar = Normalizer2.codePointAt(nfdString, sourceIndex)
                sourceCC = CollationNorm.combiningClass(sourceChar)
            }
            if (decompIndex >= decomp.length) break
            val decompChar = Normalizer2.codePointAt(decomp, decompIndex)
            decompCC = CollationNorm.combiningClass(decompChar)
            if (decompCC == 0) {
                return false
            } else if (sourceCC < decompCC) {
                return false
            } else if (decompCC < sourceCC) {
                Normalizer2.appendCodePoint(newNFDString, decompChar)
                decompIndex += Normalizer2.charCount(decompChar)
            } else if (decompChar != sourceChar) {
                return false
            } else {
                Normalizer2.appendCodePoint(newNFDString, decompChar)
                decompIndex += Normalizer2.charCount(decompChar)
                sourceIndex += Normalizer2.charCount(decompChar)
                sourceChar = Collation.SENTINEL_CP
            }
        }
        if (sourceChar >= 0) {
            if (sourceCC < decompCC) return false
            newNFDString.append(nfdString, sourceIndex, nfdString.length)
            newString.append(nfdString, sourceIndex, nfdString.length)
        } else if (decompIndex < decomp.length) {
            newNFDString.append(decomp, decompIndex, decomp.length)
        }
        return true
    }

    private fun equalSubSequences(left: CharSequence, leftStartIn: Int, right: CharSequence, rightStartIn: Int): Boolean {
        var leftStart = leftStartIn
        var rightStart = rightStartIn
        val leftLength = left.length
        if (leftLength - leftStart != right.length - rightStart) return false
        while (leftStart < leftLength) {
            if (left[leftStart++] != right[rightStart++]) return false
        }
        return true
    }

    private fun ignorePrefix(s: CharSequence): Boolean = !CollationNorm.isFcd(s)

    private fun ignoreString(s: CharSequence): Boolean = !CollationNorm.isFcd(s) || Hangul.isHangul(s[0].code)

    private fun closeOverComposites() {
        for (c in COMPOSITES) {
            val nfdString = CollationNorm.decomposition(c)!!
            cesLength = dataBuilder.getCEs(nfdString, ces, 0)
            if (cesLength > Collation.MAX_EXPANSION_LENGTH) continue
            val composite = StringBuilder().also { Normalizer2.appendCodePoint(it, c) }.toString()
            addIfDifferent("", composite, ces, cesLength, Collation.UNASSIGNED_CE32)
        }
    }

    private fun addIfDifferent(prefix: CharSequence, str: CharSequence, newCEs: LongArray, newCEsLength: Int, ce32In: Int): Int {
        var ce32 = ce32In
        val oldCEs = LongArray(Collation.MAX_EXPANSION_LENGTH)
        val oldCEsLength = dataBuilder.getCEs(prefix, str, oldCEs, 0)
        if (!sameCEs(newCEs, newCEsLength, oldCEs, oldCEsLength)) {
            if (ce32 == Collation.UNASSIGNED_CE32) ce32 = dataBuilder.encodeCEs(newCEs, newCEsLength)
            dataBuilder.addCE32(prefix, str, ce32)
        }
        return ce32
    }

    private fun makeTailoredCEs() {
        val primaries = CollationWeights()
        val secondaries = CollationWeights()
        val tertiaries = CollationWeights()
        val nodesArray = nodes.buffer()
        for (rpi in 0 until rootPrimaryIndexes.size) {
            var i = rootPrimaryIndexes[rpi]
            var node = nodesArray[i]
            var p = weight32FromNode(node)
            var s = if (p == 0L) 0 else Collation.COMMON_WEIGHT16
            var t = s
            var q = 0
            var pIsTailored = false
            var sIsTailored = false
            var tIsTailored = false
            val pIndex = if (p == 0L) 0 else rootElements.findPrimary(p)
            var nextIndex = nextIndexFromNode(node)
            while (nextIndex != 0) {
                i = nextIndex
                node = nodesArray[i]
                nextIndex = nextIndexFromNode(node)
                val strength = strengthFromNode(node)
                if (strength == Collator.QUATERNARY) {
                    if (q == 3) throw UnsupportedOperationException("quaternary tailoring gap too small")
                    ++q
                } else {
                    if (strength == Collator.TERTIARY) {
                        if (isTailoredNode(node)) {
                            if (!tIsTailored) {
                                val tCount = countTailoredNodes(nodesArray, nextIndex, Collator.TERTIARY) + 1
                                val tLimit: Int
                                if (t == 0) {
                                    t = rootElements.getTertiaryBoundary() - 0x100
                                    tLimit = rootElements.getFirstTertiaryCE().toInt() and Collation.ONLY_TERTIARY_MASK
                                } else if (!pIsTailored && !sIsTailored) {
                                    tLimit = rootElements.getTertiaryAfter(pIndex, s, t)
                                } else if (t == Collation.BEFORE_WEIGHT16) {
                                    tLimit = Collation.COMMON_WEIGHT16
                                } else {
                                    tLimit = rootElements.getTertiaryBoundary()
                                }
                                tertiaries.initForTertiary()
                                if (!tertiaries.allocWeights(t.toLong(), tLimit.toLong(), tCount)) throw UnsupportedOperationException("tertiary tailoring gap too small")
                                tIsTailored = true
                            }
                            t = tertiaries.nextWeight().toInt()
                        } else {
                            t = weight16FromNode(node)
                            tIsTailored = false
                        }
                    } else {
                        if (strength == Collator.SECONDARY) {
                            if (isTailoredNode(node)) {
                                if (!sIsTailored) {
                                    val sCount = countTailoredNodes(nodesArray, nextIndex, Collator.SECONDARY) + 1
                                    val sLimit: Int
                                    if (s == 0) {
                                        s = rootElements.getSecondaryBoundary() - 0x100
                                        sLimit = (rootElements.getFirstSecondaryCE() shr 16).toInt()
                                    } else if (!pIsTailored) {
                                        sLimit = rootElements.getSecondaryAfter(pIndex, s)
                                    } else if (s == Collation.BEFORE_WEIGHT16) {
                                        sLimit = Collation.COMMON_WEIGHT16
                                    } else {
                                        sLimit = rootElements.getSecondaryBoundary()
                                    }
                                    if (s == Collation.COMMON_WEIGHT16) s = rootElements.getLastCommonSecondary()
                                    secondaries.initForSecondary()
                                    if (!secondaries.allocWeights(s.toLong(), sLimit.toLong(), sCount)) throw UnsupportedOperationException("secondary tailoring gap too small")
                                    sIsTailored = true
                                }
                                s = secondaries.nextWeight().toInt()
                            } else {
                                s = weight16FromNode(node)
                                sIsTailored = false
                            }
                        } else {
                            if (!pIsTailored) {
                                val pCount = countTailoredNodes(nodesArray, nextIndex, Collator.PRIMARY) + 1
                                val isCompressible = baseData.isCompressiblePrimary(p)
                                val pLimit = rootElements.getPrimaryAfter(p, pIndex, isCompressible)
                                primaries.initForPrimary(isCompressible)
                                if (!primaries.allocWeights(p, pLimit, pCount)) throw UnsupportedOperationException("primary tailoring gap too small")
                                pIsTailored = true
                            }
                            p = primaries.nextWeight()
                            s = Collation.COMMON_WEIGHT16
                            sIsTailored = false
                        }
                        t = if (s == 0) 0 else Collation.COMMON_WEIGHT16
                        tIsTailored = false
                    }
                    q = 0
                }
                if (isTailoredNode(node)) nodesArray[i] = Collation.makeCE(p, s, t, q)
            }
        }
    }

    private class CEFinalizer(private val finalCEs: LongArray) : CollationDataBuilder.CEModifier {
        override fun modifyCE32(ce32: Int): Long =
            if (isTempCE32(ce32)) finalCEs[indexFromTempCE32(ce32)] or ((ce32 and 0xc0).toLong() shl 8) else Collation.NO_CE

        override fun modifyCE(ce: Long): Long = if (isTempCE(ce)) finalCEs[indexFromTempCE(ce)] or (ce and 0xc000) else Collation.NO_CE
    }

    private fun finalizeCEs() {
        val newBuilder = CollationDataBuilder()
        newBuilder.initForTailoring(baseData)
        newBuilder.copyFrom(dataBuilder, CEFinalizer(nodes.buffer()))
        dataBuilder = newBuilder
    }

    private companion object {
        const val CLOSURE_LOOP_LIMIT = 6560
        const val MAX_INDEX = 0xfffff
        const val HAS_BEFORE2 = 0x40
        const val HAS_BEFORE3 = 0x20
        const val IS_TAILORED = 8

        /** Code points with a canonical decomposition (`[:NFD_QC=N:]`) except Hangul syllables. */
        val COMPOSITES: IntArray by lazy {
            Normalizer2Data.nfc.codePointsWithCccOrDecomposition()
                .filter { !Hangul.isHangul(it) && CollationNorm.decomposition(it) != null }
                .sorted().toIntArray()
        }

        fun sameCEs(ces1: LongArray, ces1Length: Int, ces2: LongArray, ces2Length: Int): Boolean {
            if (ces1Length != ces2Length) return false
            for (i in 0 until ces1Length) if (ces1[i] != ces2[i]) return false
            return true
        }

        fun countTailoredNodes(nodesArray: LongArray, iIn: Int, strength: Int): Int {
            var i = iIn
            var count = 0
            while (true) {
                if (i == 0) break
                val node = nodesArray[i]
                if (strengthFromNode(node) < strength) break
                if (strengthFromNode(node) == strength) {
                    if (isTailoredNode(node)) ++count else break
                }
                i = nextIndexFromNode(node)
            }
            return count
        }

        fun tempCEFromIndexAndStrength(index: Int, strength: Int): Long =
            0x4040000006002000L + ((index and 0xfe000).toLong() shl 43) + ((index and 0x1fc0).toLong() shl 42) +
                ((index and 0x3f) shl 24) + (strength shl 8)

        fun indexFromTempCE(tempCEIn: Long): Int {
            val tempCE = tempCEIn - 0x4040000006002000L
            return ((tempCE shr 43).toInt() and 0xfe000) or ((tempCE shr 42).toInt() and 0x1fc0) or ((tempCE shr 24).toInt() and 0x3f)
        }

        fun strengthFromTempCE(tempCE: Long): Int = (tempCE.toInt() shr 8) and 3

        fun isTempCE(ce: Long): Boolean {
            val sec = ce.toInt() ushr 24
            return sec in 6..0x45
        }

        fun indexFromTempCE32(tempCE32In: Int): Int {
            val tempCE32 = tempCE32In - 0x40400620
            return ((tempCE32 shr 11) and 0xfe000) or ((tempCE32 shr 10) and 0x1fc0) or ((tempCE32 shr 8) and 0x3f)
        }

        fun isTempCE32(ce32: Int): Boolean = (ce32 and 0xff) >= 2 && ((ce32 shr 8) and 0xff) in 6..0x45

        fun ceStrength(ce: Long): Int = when {
            isTempCE(ce) -> strengthFromTempCE(ce)
            (ce and 0xff00000000000000UL.toLong()) != 0L -> Collator.PRIMARY
            (ce.toInt() and 0xff000000.toInt()) != 0 -> Collator.SECONDARY
            ce != 0L -> Collator.TERTIARY
            else -> Collator.IDENTICAL
        }

        fun nodeFromWeight32(weight32: Long): Long = weight32 shl 32

        fun nodeFromWeight16(weight16: Int): Long = weight16.toLong() shl 48

        fun nodeFromPreviousIndex(previous: Int): Long = previous.toLong() shl 28

        fun nodeFromNextIndex(next: Int): Long = (next shl 8).toLong()

        fun nodeFromStrength(strength: Int): Long = strength.toLong()

        fun weight32FromNode(node: Long): Long = node ushr 32

        fun weight16FromNode(node: Long): Int = (node shr 48).toInt() and 0xffff

        fun previousIndexFromNode(node: Long): Int = (node shr 28).toInt() and MAX_INDEX

        fun nextIndexFromNode(node: Long): Int = (node.toInt() shr 8) and MAX_INDEX

        fun strengthFromNode(node: Long): Int = node.toInt() and 3

        fun nodeHasBefore2(node: Long): Boolean = (node and HAS_BEFORE2.toLong()) != 0L

        fun nodeHasBefore3(node: Long): Boolean = (node and HAS_BEFORE3.toLong()) != 0L

        fun nodeHasAnyBefore(node: Long): Boolean = (node and (HAS_BEFORE2 or HAS_BEFORE3).toLong()) != 0L

        fun isTailoredNode(node: Long): Boolean = (node and IS_TAILORED.toLong()) != 0L

        fun changeNodePreviousIndex(node: Long, previous: Int): Long = (node and 0xffff00000fffffffUL.toLong()) or nodeFromPreviousIndex(previous)

        fun changeNodeNextIndex(node: Long, next: Int): Long = (node and 0xfffffffff00000ffUL.toLong()) or nodeFromNextIndex(next)
    }
}
