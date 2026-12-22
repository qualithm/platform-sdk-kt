// Checks the client against a live API: lists the team's devices, creates a scope that a retry
// can't duplicate, and pages through a list. It deletes the scopes it creates.
//     QUALITHM_API_TOKEN=qm_tok_... ./gradlew runExample -Pexample=smoke
package smoke

import com.qualithm.platform.PlatformClient
import com.qualithm.platform.PlatformError
import com.qualithm.platform.generated.apis.DevicesApi
import com.qualithm.platform.generated.apis.ScopesApi
import com.qualithm.platform.generated.apis.TeamsApi
import com.qualithm.platform.generated.models.CreateScopeRequest
import com.qualithm.platform.generated.models.ZoneId
import java.util.UUID
import kotlin.system.exitProcess

private const val MAX_PAGES = 5

private class Scopes(private val platform: PlatformClient, private val teamId: String) {
    private val created = linkedSetOf<String>()

    fun create(request: CreateScopeRequest, key: String = newKey()): String {
        val scope = platform.call { api(::ScopesApi).createScope(teamId, request, key) }
        created.add(scope.`data`.id)
        return scope.`data`.id
    }

    /** The IDs on each page of the scopes under [parentId], one scope to a page. */
    fun pages(parentId: String): List<List<String>> {
        val pages = mutableListOf<List<String>>()
        var cursor: String? = null
        do {
            val page = platform.call {
                api(::ScopesApi)
                    .listScopes(teamId, parentId = parentId, limit = 1, cursor = cursor)
            }
            pages.add(page.`data`.items.map { it.id })
            cursor = page.`data`.nextCursor
        } while (cursor != null && pages.size < MAX_PAGES)
        return pages
    }

    /** Newest first: a scope with scopes under it can't be deleted. */
    fun deleteCreated() {
        for (id in created.reversed()) {
            platform.call { api(::ScopesApi).deleteScope(teamId, id) }
        }
    }
}

private fun newKey(): String = UUID.randomUUID().toString()

private fun smoke(platform: PlatformClient) {
    // An API token belongs to one team, so its team list has exactly that team.
    val team = platform.call { api(::TeamsApi).listTeams() }.`data`.items.firstOrNull()
    checkNotNull(team) { "the token has no team" }

    val devices = platform.call { api(::DevicesApi).listDevices(team.id, limit = 20) }
    println("listed ${devices.`data`.items.size} devices")

    val scopes = Scopes(platform, team.id)
    try {
        // The same key and body return the first response, so a retry never creates a second scope.
        val request = CreateScopeRequest("Smoke ${newKey().take(8)}", zone = ZoneId.SG_SIN_A)
        val key = newKey()
        val parentId = scopes.create(request, key)
        check(scopes.create(request, key) == parentId) {
            "a retry with the same key created a second scope"
        }
        println("created one scope from two requests with the same key")

        val children =
            setOf(
                scopes.create(CreateScopeRequest("First", parentId = parentId)),
                scopes.create(CreateScopeRequest("Second", parentId = parentId)),
            )
        val pages = scopes.pages(parentId)
        check(pages.size == 2 && pages.flatten().toSet() == children) {
            "expected 2 pages with 2 scopes, got ${pages.size} with ${pages.flatten().size}"
        }
        println("listed 2 scopes over 2 pages")
    } finally {
        scopes.deleteCreated()
    }
}

fun main() {
    try {
        smoke(PlatformClient())
        println("ok")
    } catch (error: PlatformError) {
        System.err.println("smoke: ${error.message} (${error.code.value})")
        exitProcess(1)
    } catch (error: IllegalStateException) {
        System.err.println("smoke: ${error.message}")
        exitProcess(1)
    }
}
