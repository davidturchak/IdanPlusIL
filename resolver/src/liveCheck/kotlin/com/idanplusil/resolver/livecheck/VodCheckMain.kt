package com.idanplusil.resolver.livecheck

import com.idanplusil.resolver.config.BundledDefaults
import com.idanplusil.resolver.config.ConfigLoader
import com.idanplusil.resolver.http.HttpClientFactory
import com.idanplusil.resolver.vod.VodError
import com.idanplusil.resolver.vod.VodItem
import com.idanplusil.resolver.vod.VodResult
import com.idanplusil.resolver.vod.VodService
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/**
 * Walks every visible VOD provider once, the way a viewer would: home screen,
 * the first programme, its first season, its first episode, and that episode's
 * manifest.
 *
 * One path per provider and nothing more, deliberately. These sites sit behind
 * bot managers that flag clients by request volume; a harness that crawled the
 * catalogue would get this machine challenged and make every later run lie.
 * Providers run one after another for the same reason.
 *
 * BLOCKED is reported separately from FAIL: it means the site served a bot
 * check, which says nothing about whether the parser still works.
 */
fun main(args: Array<String>): Unit = runBlocking {
    val configText = args.firstOrNull { it.startsWith("--config=") }
        ?.removePrefix("--config=")
        ?.let { File(it).takeIf(File::exists)?.readText() }
        ?: BundledDefaults.readText()
        ?: error("no channel config available")
    val only = args.firstOrNull { it.startsWith("--provider=") }?.removePrefix("--provider=")

    val parsed = ConfigLoader { id, e -> println("  ! bad config entry '$id': ${e.message}") }.parse(configText)
    // A provider named explicitly is checked even while hidden ("show": false):
    // that is how a hidden provider gets verified before it is switched back on.
    val config = if (only == null) parsed else parsed.copy(
        vod = parsed.vod?.mapValues { (id, cfg) -> if (id == only) cfg.copy(show = true) else cfg }
    )
    val service = VodService(VodService.defaultTechniques(), HttpClientFactory())
    val providers = service.providers(config).filter { only == null || it.id == only }
    println("Checking ${providers.size} VOD providers…\n")

    var failures = 0
    for (provider in providers) {
        println("== ${provider.id} (${provider.title})")
        val status = check(service, config, provider.id)
        println("   -> $status\n")
        if (status == "FAIL") failures++
    }
    exitProcess(if (failures > 0) 1 else 0)
}

private suspend fun check(
    service: VodService,
    config: com.idanplusil.resolver.config.RemoteChannelConfig,
    providerId: String,
): String {
    val home = when (val r = service.home(providerId, config)) {
        is VodResult.Ok -> r.value
        is VodResult.Failed -> return report("home", r)
    }
    home.forEach { println("   section %-24s %4d items".format(it.title.take(24), it.items.size)) }
    val first = home.firstOrNull()?.items?.firstOrNull() ?: return "FAIL".also { println("   home has no items") }

    val episode = when (first) {
        is VodItem.Episode -> first.episode
        is VodItem.Show -> {
            println("   show     ${first.show.title}  ${first.show.key}")
            val seasons = when (val r = service.seasons(first.show, config)) {
                is VodResult.Ok -> r.value
                is VodResult.Failed -> return report("seasons", r)
            }
            println("   seasons  ${seasons.joinToString { it.title }}")
            val season = seasons.firstOrNull() ?: return "FAIL".also { println("   no seasons") }
            val episodes = when (val r = service.episodes(season, first.show, config)) {
                is VodResult.Ok -> r.value
                is VodResult.Failed -> return report("episodes", r)
            }
            println("   episodes ${episodes.size} in '${season.title}'")
            episodes.firstOrNull() ?: return "FAIL".also { println("   no episodes") }
        }
    }
    println("   episode  ${episode.title}  ${episode.key.take(90)}")

    val options = when (val r = service.streams(episode, config)) {
        is VodResult.Ok -> r.value
        is VodResult.Failed -> return report("streams", r)
    }
    val probes = options.take(3).map { ManifestProbe.probe(it) }
    probes.forEach { p ->
        println("   ${if (p.playable) "ok  " else "FAIL"} ${p.note.take(40).padEnd(40)} ${p.option.url.take(80)}")
    }
    return if (probes.any { it.playable }) "OK" else "FAIL"
}

private fun report(stage: String, failure: VodResult.Failed): String {
    println("   $stage failed: ${failure.error} ${failure.message.orEmpty()}")
    return if (failure.error == VodError.Blocked) "BLOCKED" else "FAIL"
}
