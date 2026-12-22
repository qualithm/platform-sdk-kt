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

private fun newKey(): String = UUID.randomUUID().toString()

private fun smoke(platform: PlatformClient) {
    // An API token belongs to one team, so its team list has exactly that team.
    val team = platform.call { api(::TeamsApi).listTeams() }.`data`.items.first()
    val devices = platform.call { api(::DevicesApi).listDevices(team.id, limit = 20) }
    println("listed ${devices.`data`.items.size} devices")

    val created = mutableListOf<String>()
    fun create(request: CreateScopeRequest, key: String): String {
        val scope = platform.call { api(::ScopesApi).createScope(team.id, request, key) }
        created.add(scope.`data`.id)
        return scope.`data`.id
    }

    try {
        // The same key and body return the first response, so a retry never creates another scope.
        val request = CreateScopeRequest("Smoke ${newKey().take(8)}", ZoneId.SG_SIN_A)
        val key = newKey()
        val parent = create(request, key)
        check(create(request, key) == parent) { "a retry with the same key made a second scope" }
        println("created one scope from two requests with the same key")

        val first = create(CreateScopeRequest("First", parentId = parent), newKey())
        val second = create(CreateScopeRequest("Second", parentId = parent), newKey())
        val scopes = platform.api(::ScopesApi)
        val one = platform.call { scopes.listScopes(team.id, null, parent, 1) }.`data`
        val next = one.nextCursor
        val two = platform.call { scopes.listScopes(team.id, null, parent, 1, next) }.`data`
        val listed = (one.items + two.items).map { it.id }.toSet()
        check(listed == setOf(first, second)) { "expected each scope on its own page" }
        check(two.nextCursor == null) { "expected the second page to be the last" }
        println("listed 2 scopes over 2 pages")
    } finally {
        // Newest first: a scope with scopes under it can't be deleted.
        for (id in created.distinct().reversed()) {
            platform.call { api(::ScopesApi).deleteScope(team.id, id) }
        }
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
