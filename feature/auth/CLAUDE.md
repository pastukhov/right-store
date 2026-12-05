# Auth Feature

The primary sign-in button requests a device code directly from GitHub with the Right Store OAuth client ID. The app polls GitHub and resumes the pending device session after recreation. A personal access token is available under additional sign-in options.

## PAT path (last resort)

`signInWithPat(token)`:
1. Client-side format check (rejects obvious paste-errors; needs `ghp_` / `github_pat_` prefix).
2. Network check against GitHub `/user`. 401 -> `PatRejectedException(BadCredentials)`, 403 -> `InsufficientScope`, other 4xx -> `Other(statusCode)`. On reject the sheet stays open.
3. If GitHub is unreachable (timeout/DNS/block, or a 5xx) the token persists optimistically; the whole reason this path exists is for users who can't reach GitHub reliably. A bad-but-unreachable token surfaces a 401 on the first authenticated call.

## Notes

- Errors: the repository fails with `AuthException` (`Unreachable` for I/O, timeouts, proxy failures and backend 5xx; `RateLimited` for a 429; `Denied`; `CodeExpired`; `Failed`) and `PatRejectedException` for the PAT path. The ViewModel keeps `AuthError` / `PatError` in state and the Root picks the string, so no exception text reaches the screen.
- Token stored via `TokenStore` (`DefaultTokenStore`: KSafe-encrypted, migrates the legacy DataStore entry once). Only `AuthenticationViewModel` collects `accessTokenFlow`, on the injected app `CoroutineScope`.
- `GitHubAuthApi` and `WebAuthApi` are Koin singles. Their clients come from `createPlatformHttpClient` with the `ProxyScope.DISCOVERY` proxy ("Search & metadata" in Tweaks) and are rebuilt when it changes, so every sign-in path follows the user's proxy.
- Set `GITHUB_CLIENT_ID` in `local.properties` to override the built-in OAuth app for local builds.
