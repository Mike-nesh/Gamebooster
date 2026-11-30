package com.thapp.gamebooster.compat.detector

import com.thapp.gamebooster.domain.policies.topology.TopologyParser as DomainTopologyParser

internal object TopologyParser {
    fun cpus(raw: String?): List<Int>? = DomainTopologyParser.cpus(raw)
    fun frequencies(raw: String?): List<Long>? = DomainTopologyParser.frequencies(raw)
    fun words(raw: String?): List<String>? = DomainTopologyParser.words(raw)
    fun frequency(raw: String?): Long? = DomainTopologyParser.frequency(raw)
}
