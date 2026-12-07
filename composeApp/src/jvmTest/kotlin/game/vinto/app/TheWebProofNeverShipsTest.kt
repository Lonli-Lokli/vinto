package game.vinto.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The web proof's trigger never reaches a published site (vinto/sentry-7817278407-original-failure,
 * D-2 and AC-8).
 *
 * The trigger joins the web build only when it is asked for by name, and nothing here asks: but a
 * flag can be passed by mistake, and a default can change. So both workflows that publish the web
 * client search the dist they built for the trigger's marker (`tools/web-proof-check.mjs`), after
 * the build and before anything leaves the runner, in a step with no condition on it, and neither
 * names the flag that would put the trigger in. Nothing runs a workflow to notice, so this reads
 * them, as `WebSourceMapsStayUnpublishedTest` does.
 *
 * Commented lines are skipped throughout: a comment that explains the check is not the check, and
 * one that names the flag to say it is never passed is not passing it.
 */
class TheWebProofNeverShipsTest {

    private val workflows = File("../.github/workflows")

    /** The two workflows that build the web client and publish it: the site, and each preview. */
    private val publishers = listOf("deploy-web.yml", "preview-web.yml")

    /** The check, run on the dist the build wrote, asking that the marker be absent. */
    private val absentCheck = Regex(
        """node\s+tools/web-proof-check\.mjs\s+""" + """\S*(DIST|productionExecutable)\S*\s+--absent\b""",
    )

    /** A wrangler call that sends something to Cloudflare; a `--dry-run` is told apart where it is used. */
    private val publish = Regex("""wrangler@\S*\s+(deploy|versions upload)""")

    private fun linesOf(name: String): List<String> =
        File(workflows, name).readLines().map { if (it.trimStart().startsWith("#")) "" else it }

    private fun checksTheDist(line: String) = absentCheck.containsMatchIn(line)

    /**
     * A step that takes up what the build wrote: the wasm symbols, the source maps sent to Sentry,
     * the site sent to Cloudflare. The check comes before all of them, beside the build, so a dist
     * that carries the trigger stops the run before any of it is handed on.
     */
    private fun takesUpTheDist(line: String) =
        "node tools/wasm-symbols.mjs" in line ||
            "node tools/upload-web-sourcemaps.mjs" in line ||
            publishes(line)

    private fun publishes(line: String) = publish.containsMatchIn(line) && "--dry-run" !in line

    @Test
    fun bothWebPublishersAreFound() {
        // Without this the tests below could pass by reading nothing.
        val missing = publishers.filterNot { File(workflows, it).isFile }
        assertTrue(missing.isEmpty(), "no workflow named $missing in ${workflows.absolutePath}")
    }

    @Test
    fun eachPublisherSearchesItsDistForTheTriggerBeforeAnythingLeaves() {
        for (name in publishers) {
            val lines = linesOf(name)

            val build = lines.indexOfFirst { "wasmJsBrowserDistribution" in it }
            assertTrue(build >= 0, "$name no longer builds the web client; read this test again")

            val check = lines.indexOfFirst(::checksTheDist)
            assertTrue(
                check >= 0,
                "$name never runs `node tools/web-proof-check.mjs <the dist> --absent` on what it built",
            )
            assertTrue(build < check, "$name searches the dist for the trigger before building it")

            val leaves = lines.indexOfFirst(::takesUpTheDist)
            assertTrue(leaves >= 0, "$name no longer does anything with the dist; read this test again")
            assertTrue(check < leaves, "$name hands the dist on before searching it for the trigger")

            val step = lines.subList(0, check).indexOfLast { it.trimStart().startsWith("- name:") }
            val condition = lines.subList(step, check).firstOrNull { it.trimStart().startsWith("if:") }
            assertTrue(
                condition == null,
                "$name searches for the trigger only `$condition`; it must be unconditional",
            )
        }
    }

    @Test
    fun noPublisherAsksForTheTrigger() {
        for (name in publishers) {
            val asks = linesOf(name).filter { "vinto.webProof" in it }
            assertTrue(asks.isEmpty(), "$name names the web proof's flag: $asks")
        }
    }
}
