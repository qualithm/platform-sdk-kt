# Examples

Each example reads the API token from `QUALITHM_API_TOKEN`. Create one in the Qualithm app, on the
team page under **API tokens**.

| Example                              | Description                                                                                        |
| ------------------------------------ | -------------------------------------------------------------------------------------------------- |
| [`listdevices`](listdevices/Main.kt) | List the devices in the token's team, and report a `PlatformError`                                 |
| [`smoke`](smoke/Main.kt)             | Check the client against a live API: create a scope, retry it, page through a list, then delete it |

```bash
QUALITHM_API_TOKEN=<your-api-token> ./gradlew runExample -Pexample=listdevices
QUALITHM_API_TOKEN=<your-api-token> ./gradlew runExample -Pexample=smoke
```
