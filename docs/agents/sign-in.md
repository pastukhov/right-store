# Sign-in and the backend

## GitHub sign-in

Right Store starts and polls GitHub Device Flow directly with its registered public OAuth client ID. A local build can override the ID in `local.properties` with `GITHUB_CLIENT_ID`. Enable Device Flow in the corresponding OAuth app. Personal access token sign-in is also available.

## The `X-GitHub-Token` header

The client attaches the user's token as `X-GitHub-Token` when `TokenStore.currentToken()` is non-null on `/v1/search`, `/v1/search/explore`, `/v1/repo` (including `POST .../refresh`), `/v1/releases`, `/v1/readme`, `/v1/user` and `/v1/users/{user}/repos`. The backend re-sends it as `Authorization: token $token` to GitHub; without it, the backend round-robins a pool of 4 service tokens.

- An upstream 401 comes back as a backend `502` and is treated like "GitHub unreachable": the client falls back through `shouldFallbackToGithubOrRethrow`.
- A `429` gets no fallback (the same limit applies), only backoff.
- `UnauthorizedInterceptor` sits only on the direct-GitHub client; `UserSessionRepositoryImpl` debounces consecutive 401s by token snapshot.
