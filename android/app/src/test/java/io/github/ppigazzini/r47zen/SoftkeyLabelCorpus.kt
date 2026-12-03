package io.github.ppigazzini.r47zen

/**
 * Every distinct softkey label upstream draws, which run_softkey_parity_contract.sh
 * exports to softkey-labels/upstream-labels.txt and holds fresh.
 */
internal object SoftkeyLabelCorpus {
    private const val PATH = "softkey-labels/upstream-labels.txt"

    val labels: List<String> by lazy {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(PATH)) { "missing $PATH" }
        stream.bufferedReader(Charsets.UTF_8).use { reader -> reader.readLines().filter(String::isNotEmpty) }
    }
}
