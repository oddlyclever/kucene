package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

internal object TransliteratorRegistry {
    private val customInstances = HashMap<String, Transliterator>()
    private val algorithmicFactories = LinkedHashMap<String, (String) -> Transliterator>()
    private val specialInverses = HashMap<String, String>()

    init {
        registerBuiltIns()
    }

    private fun key(id: String): String = id.trim().lowercase()

    fun findSpecialInverse(target: String): String? = specialInverses[target.lowercase()]

    fun registerInstance(trans: Transliterator) {
        customInstances[key(trans.id)] = trans
    }

    fun getAvailableIDs(): Set<String> {
        val out = LinkedHashSet<String>()
        out.addAll(algorithmicFactories.keys)
        out.addAll(customInstances.values.map { it.id })
        ICUTransliterators.currentSource()?.availableRuleIDs()?.let { out.addAll(it) }
        return out
    }

    fun getInstance(id: String, dir: Int): Transliterator {
        require(dir == Transliterator.FORWARD || dir == Transliterator.REVERSE) {
            "Invalid transliterator direction: $dir"
        }
        val spec = TransliteratorIDParser.parseCompoundID(id, dir)
        if (spec.steps.isEmpty()) {
            return NullTransliterator().apply { if (spec.globalFilter != null) setFilter(spec.globalFilter) }
        }
        if (spec.steps.size == 1) {
            val step = spec.steps[0]
            val inst = instantiateSingle(step.basicID, dir, HashSet())
            val combinedFilter = when {
                spec.globalFilter != null -> spec.globalFilter
                step.filter != null -> UnicodeSet(step.filter)
                else -> null
            }
            if (combinedFilter != null) inst.setFilter(combinedFilter)
            return inst
        }
        val children = spec.steps.map { step ->
            val inst = instantiateSingle(step.basicID, dir, HashSet())
            if (step.filter != null) inst.setFilter(UnicodeSet(step.filter))
            inst
        }
        return CompoundTransliterator(id, children, spec.globalFilter)
    }

    private fun instantiateSingle(basicID: String, dir: Int, visited: MutableSet<String>): Transliterator {
        val normalizedKey = key(basicID)
        require(visited.add("$dir:$normalizedKey")) { "Circular transliterator alias involving \"$basicID\"" }

        customInstances[normalizedKey]?.let { return cloneOrReuse(it) }

        val canonicalBuiltin = findAlgorithmicKey(basicID)
        if (canonicalBuiltin != null) {
            return algorithmicFactories.getValue(canonicalBuiltin)(canonicalBuiltin)
        }

        // Resolve Any-<Target> before checking rule pack so Any-Latin / Any-<Script> dispatch works dynamically
        val (src, tgt, variant) = TransliteratorIDParser.parseBasicID(basicID)

        // Check registered optional rule/alias pack (`kucene-analysis-icu-translit`)
        val ruleSource = ICUTransliterators.currentSource()
        if (ruleSource != null) {
            // Prefer exact rule match, then exact alias, then script-normalized rule, then alias.
            ruleSource.ruleResource(basicID)?.let { rr ->
                return TransliteratorParser.createFromRules(basicID, rr.rules, rr.direction)
            }
            val directAlias = ruleSource.aliasTarget(basicID)
                ?: resolveRuleKey(ruleSource, basicID)?.let { rr ->
                    return TransliteratorParser.createFromRules(basicID, rr.rules, rr.direction)
                }?.let { null }
            val alias = directAlias ?: resolveAliasKey(ruleSource, basicID)
            if (alias != null) {
                val targetSpec = TransliteratorIDParser.parseCompoundID(alias, Transliterator.FORWARD)
                if (targetSpec.steps.size == 1 && targetSpec.globalFilter == null && targetSpec.steps[0].filter == null) {
                    return instantiateSingle(targetSpec.steps[0].basicID, Transliterator.FORWARD, visited)
                }
                val children = targetSpec.steps.map { s ->
                    instantiateSingle(s.basicID, Transliterator.FORWARD, visited).also {
                        if (s.filter != null) it.setFilter(UnicodeSet(s.filter))
                    }
                }
                return CompoundTransliterator(basicID, children, targetSpec.globalFilter)
            }
        }

        if (src.equals("Any", ignoreCase = true) && !tgt.equals("Any", ignoreCase = true)) {
            val targetScript = TransliteratorIDParser.parseScriptOrNull(tgt)
            val fullTarget = if (variant != null) "$tgt/$variant" else tgt
            return AnyTransliterator(basicID, fullTarget, targetScript)
        }

        // Same-script identity (e.g., Latin-Latin from AnyTransliterator or alias check)
        val srcScript = TransliteratorIDParser.parseScriptOrNull(src)
        val tgtScript = TransliteratorIDParser.parseScriptOrNull(tgt)
        if (srcScript != UScript.INVALID_CODE && srcScript == tgtScript && variant == null) {
            return NullTransliterator()
        }

        if (ruleSource == null) {
            throw UnsupportedOperationException(
                "Transliterator \"$basicID\" requires kucene-analysis-icu-translit",
            )
        }
        throw IllegalArgumentException("Illegal or unknown transliterator ID: \"$basicID\"")
    }

    private fun cloneOrReuse(trans: Transliterator): Transliterator = when (trans) {
        is RuleBasedTransliterator -> trans.cloneUnfiltered()
        else -> trans
    }

    private fun findAlgorithmicKey(basicID: String): String? {
        val k = key(basicID)
        for (registered in algorithmicFactories.keys) {
            if (registered.lowercase() == k) return registered
        }
        return null
    }

    private fun resolveAliasKey(source: ICUTransliteratorSource, basicID: String): String? {
        for (cand in candidateIDVariants(basicID)) {
            source.aliasTarget(cand)?.let { return it }
        }
        return null
    }

    private fun resolveRuleKey(source: ICUTransliteratorSource, basicID: String): RuleResource? {
        for (cand in candidateIDVariants(basicID)) {
            source.ruleResource(cand)?.let { return it }
        }
        return null
    }

    private fun candidateIDVariants(basicID: String): List<String> {
        val (src, tgt, variant) = TransliteratorIDParser.parseBasicID(basicID)
        val out = LinkedHashSet<String>()
        out.add(basicID)
        val srcShort = scriptShortOrKeep(src)
        val tgtShort = scriptShortOrKeep(tgt)
        val srcLong = scriptLongOrKeep(src)
        val tgtLong = scriptLongOrKeep(tgt)
        out.add(TransliteratorIDParser.specsToID(srcShort, tgtShort, variant))
        out.add(TransliteratorIDParser.specsToID(srcLong, tgtLong, variant))
        out.add(TransliteratorIDParser.specsToID(srcShort, tgtLong, variant))
        out.add(TransliteratorIDParser.specsToID(srcLong, tgtShort, variant))
        return out.toList()
    }

    private fun scriptShortOrKeep(name: String): String {
        val sc = TransliteratorIDParser.parseScriptOrNull(name)
        return if (sc != UScript.INVALID_CODE) UScript.getShortName(sc) else name
    }

    private fun scriptLongOrKeep(name: String): String {
        val sc = TransliteratorIDParser.parseScriptOrNull(name)
        return if (sc != UScript.INVALID_CODE) UScript.getName(sc) else name
    }

    private fun registerBuiltIns() {
        specialInverses["null"] = "Null"
        specialInverses["remove"] = "Null"
        specialInverses["nfc"] = "NFD"
        specialInverses["nfd"] = "NFC"
        specialInverses["nfkc"] = "NFKD"
        specialInverses["nfkd"] = "NFKC"
        specialInverses["fcc"] = "FCD"
        specialInverses["fcd"] = "FCC"
        specialInverses["title"] = "Lower"

        algorithmicFactories["Any-Null"] = { NullTransliterator() }
        algorithmicFactories["Any-Remove"] = { RemoveTransliterator() }
        algorithmicFactories["Any-NFC"] = { id -> NormalizationTransliterator(id, Normalizer2.NFC) }
        algorithmicFactories["Any-NFD"] = { id -> NormalizationTransliterator(id, Normalizer2.NFD) }
        algorithmicFactories["Any-NFKC"] = { id -> NormalizationTransliterator(id, Normalizer2.NFKC) }
        algorithmicFactories["Any-NFKD"] = { id -> NormalizationTransliterator(id, Normalizer2.NFKD) }
        algorithmicFactories["Any-FCC"] = { id -> NormalizationTransliterator(id, Normalizer2.NFC) }
        algorithmicFactories["Any-FCD"] = { id -> NormalizationTransliterator(id, Normalizer2.NFD, fcdOnly = true) }

        algorithmicFactories["Any-Lower"] = { id -> CaseMapTransliterator(id, CaseMapTransliterator.Kind.LOWER) }
        algorithmicFactories["Any-Upper"] = { id -> CaseMapTransliterator(id, CaseMapTransliterator.Kind.UPPER) }
        algorithmicFactories["Any-Title"] = { id -> CaseMapTransliterator(id, CaseMapTransliterator.Kind.TITLE) }
        algorithmicFactories["Any-CaseFold"] = { id -> CaseMapTransliterator(id, CaseMapTransliterator.Kind.CASEFOLD) }

        algorithmicFactories["Any-BreakInternal"] = { id -> BreakTransliterator(id) }
        algorithmicFactories["Any-Name"] = { id -> UnicodeNameTransliterator(id) }
        algorithmicFactories["Name-Any"] = { id -> NameUnicodeTransliterator(id) }

        // Escape transliterators matching ICU4J EscapeTransliterator
        algorithmicFactories["Any-Hex"] = { id -> EscapeTransliterator(id, "\\u", "", 16, 4, useGroovySurrogates = true) }
        algorithmicFactories["Any-Hex/Java"] = { id -> EscapeTransliterator(id, "\\u", "", 16, 4, useGroovySurrogates = true) }
        algorithmicFactories["Any-Hex/Unicode"] = { id -> EscapeTransliterator(id, "U+", "", 16, 4, useGroovySurrogates = false) }
        algorithmicFactories["Any-Hex/C"] = { id ->
            object : Transliterator(id) {
                private val bmp = EscapeTransliterator(id, "\\u", "", 16, 4, useGroovySurrogates = false)
                private val supp = EscapeTransliterator(id, "\\U", "", 16, 8, useGroovySurrogates = false)
                override fun handleTransliterate(text: Replaceable, offsets: Position, isIncremental: Boolean) {
                    var cursor = offsets.start
                    var limit = offsets.limit
                    while (cursor < limit) {
                        val cp = text.char32At(cursor)
                        val len = Normalizer2.charCount(cp)
                        val single = Position(offsets.contextStart, offsets.contextLimit, cursor, cursor + len)
                        if (cp < 0x10000) bmp.filteredTransliterate(text, single, isIncremental)
                        else supp.filteredTransliterate(text, single, isIncremental)
                        val delta = single.limit - (cursor + len)
                        cursor = single.limit
                        limit += delta
                        offsets.contextLimit += delta
                    }
                    offsets.limit = limit
                    offsets.start = limit
                }
            }
        }
        algorithmicFactories["Any-Hex/XML"] = { id -> EscapeTransliterator(id, "&#x", ";", 16, 1, useGroovySurrogates = false) }
        algorithmicFactories["Any-Hex/XML10"] = { id -> EscapeTransliterator(id, "&#", ";", 10, 1, useGroovySurrogates = false) }
        algorithmicFactories["Any-Hex/Perl"] = { id -> EscapeTransliterator(id, "\\x{", "}", 16, 1, useGroovySurrogates = false) }
        algorithmicFactories["Any-Hex/Plain"] = { id -> EscapeTransliterator(id, "", "", 16, 4, useGroovySurrogates = false) }

        val hexUnicode = UnescapeTransliterator.Companion.SpecEntry("U+", "", 16, 4, 6)
        val hexJava = UnescapeTransliterator.Companion.SpecEntry("\\u", "", 16, 4, 4)
        val hexC4 = UnescapeTransliterator.Companion.SpecEntry("\\u", "", 16, 4, 4)
        val hexC8 = UnescapeTransliterator.Companion.SpecEntry("\\U", "", 16, 8, 8)
        val hexXml = UnescapeTransliterator.Companion.SpecEntry("&#x", ";", 16, 1, 6)
        val hexXml10 = UnescapeTransliterator.Companion.SpecEntry("&#", ";", 10, 1, 7)
        val hexPerl = UnescapeTransliterator.Companion.SpecEntry("\\x{", "}", 16, 1, 6)

        algorithmicFactories["Hex-Any/Unicode"] = { id -> UnescapeTransliterator(id, UnescapeTransliterator.buildSpec(listOf(hexUnicode))) }
        algorithmicFactories["Hex-Any/Java"] = { id -> UnescapeTransliterator(id, UnescapeTransliterator.buildSpec(listOf(hexJava))) }
        algorithmicFactories["Hex-Any/C"] = { id -> UnescapeTransliterator(id, UnescapeTransliterator.buildSpec(listOf(hexC4, hexC8))) }
        algorithmicFactories["Hex-Any/XML"] = { id -> UnescapeTransliterator(id, UnescapeTransliterator.buildSpec(listOf(hexXml))) }
        algorithmicFactories["Hex-Any/XML10"] = { id -> UnescapeTransliterator(id, UnescapeTransliterator.buildSpec(listOf(hexXml10))) }
        algorithmicFactories["Hex-Any/Perl"] = { id -> UnescapeTransliterator(id, UnescapeTransliterator.buildSpec(listOf(hexPerl))) }
        algorithmicFactories["Hex-Any"] = { id ->
            UnescapeTransliterator(
                id,
                UnescapeTransliterator.buildSpec(listOf(hexJava, hexC8, hexPerl, hexUnicode, hexXml, hexXml10)),
            )
        }
    }
}
