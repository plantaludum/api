# Keycloak realm configuration

The realm `plantaludum` of the authentication server, kept in this repository: what the file
holds, which settings the API and its clients rely on, how a server gets them and how the file is
produced again. Console labels were checked on **Keycloak 26.0.1**.

The synchronization of user names with the API has its own guide,
[keycloak-profile-sync.md](keycloak-profile-sync.md). This page owns the realm settings it needs.

## Files

| File | Role |
|---|---|
| `dev/keycloak/plantaludum-realm.json` | The realm configuration. Loaded by an empty Keycloak at startup. |
| `dev/keycloak-export.sh` | Writes that file from the dev realm. |
| `dev/keycloak-dev-setup.sh` | Brings a dev realm created before the file up to date, and creates the dev-only test accounts and client. |
| `dev/docker-compose.yaml` | Mounts `dev/keycloak/` in `/opt/keycloak/data/import` and starts Keycloak with `--import-realm`. |

The file holds no account of a person, no password, no client secret and no key. Its only `users`
entry is the service account of the client `plantaludum-sync`, reduced to its roles: Keycloak
stores the roles of a service account nowhere else, and the entry has no credential.
`dev/keycloak-export.sh` refuses to write the file when it finds any other user, a secret, a key
or a masked value.

Keycloak generates what the file leaves out when it imports it: the signing keys of the realm and
the secrets of `plantaludum-sync` and `plantaludum-web`.

## New development environment

1. Put the login theme in place: build `keycloak-plantaludum-theme.jar` from the `keycloak-theme`
   repository and copy it to `dev/themes/`. Without it Keycloak falls back to its own pages.
2. Create `dev/.env` with `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `KEYCLOAK_DB`,
   `KEYCLOAK_ADMIN` and `KEYCLOAK_ADMIN_PASSWORD`. The file is git-ignored.
3. Start the containers:
   ```bash
   docker compose -f dev/docker-compose.yaml up -d
   ```
   The Keycloak log says `Realm 'plantaludum' imported`. On every later start it says
   `Realm 'plantaludum' already exists. Import skipped`.
4. Provide the secret of the sync client to the API, and the secret of the web client to the web
   app (see [Secrets](#secrets)).
5. Optional: create the test accounts `dev-user-a` and `dev-user-b` and the password-grant client
   `plantaludum-dev-cli`, which are not part of the file:
   ```bash
   DEV_ACCOUNTS=1 PWD_A=... PWD_B=... dev/keycloak-dev-setup.sh
   ```

A new account can then register and sign in through the client `plantaludum-mobile` or
`plantaludum-web`, and its access token carries `USER` in the `roles` claim, which the API
requires.

## Existing development environment

The import never changes a realm that already exists. A realm created before the file must be
brought up to date once:

```bash
dev/keycloak-dev-setup.sh
```

The script is idempotent. It creates the role `USER` and the `roles` claim, enables the required
action "Delete Account", adds the client role `delete-account` to the default role, enables the
page languages and creates the client `plantaludum-web` when it is missing. It never changes a
client `plantaludum-web` that exists. A realm
created by hand also needs the settings of the sync guide and the tightened redirect URI of the
table below.

To start again from the file instead, delete the realm in the console (*Realm settings* →
*Action* → *Delete*) and restart Keycloak. This deletes every account of the realm.

## Settings the API and its clients rely on

Each line is in the file. The last column says where to find it in the administration console.

### Tokens accepted by the API

| Setting | Value | Why | Console |
|---|---|---|---|
| Realm role `USER` | exists | The API grants the role `USER` from it. Without it every endpoint that requires `USER` answers 403 to a valid token ([roles-and-permissions.md](roles-and-permissions.md)). | *Realm roles* |
| Default role `default-roles-plantaludum` | composite of `USER` | Every account has the role, the accounts created before the setting included. | *Realm settings* → *User registration* → *Default roles* |
| Mapper `flat realm roles` on the client scope `roles` | claim `roles`, multivalued, in the access token only | The API reads the roles from a flat `roles` claim, not from `realm_access.roles`. | *Client scopes* → `roles` → *Mappers* |
| Default client scopes `profile` and `email` on every client used with the API | assigned | The API reads `email`, `email_verified`, `preferred_username`, `given_name` and `family_name` as mandatory claims. A token without one of them fails the request. | *Clients* → the client → *Client scopes* |

### Client `plantaludum-mobile`

| Setting | Value | Why | Console |
|---|---|---|---|
| Client authentication | off (public client) | An installed app cannot keep a secret. | *Clients* → `plantaludum-mobile` → *Settings* → *Capability config* |
| Authentication flow | *Standard flow* only | The client signs in through the browser. The password grant stays off. | same place |
| Proof key for code exchange | `S256` | The authorization code is useless without the verifier of the client. | *Advanced* → *Advanced settings* |
| Valid redirect URIs | `org.plantaludum.mobileapp:/oauth2redirect` only | The only address the client returns to. A wildcard such as `/*` would let another address receive the authorization code. | *Settings* → *Access settings* |
| Optional client scope `offline_access` | assigned | The client asks for an offline session, so that its refresh token outlives the browser session. | *Client scopes* |

### Client `plantaludum-web`

The client of the web app. The server of the web app signs in for the browser and keeps the
tokens: the browser never talks to Keycloak with a script.

| Setting | Value | Why | Console |
|---|---|---|---|
| Client authentication | on (confidential client), with a secret | The server of the web app can keep a secret. An authorization code is useless without it, and another site that learns the client id cannot act as the client. | *Clients* → `plantaludum-web` → *Settings* → *Capability config* |
| Authentication flow | *Standard flow* only | The client signs in through the browser. The password grant, the implicit flow and the service account stay off. | same place |
| Proof key for code exchange | `S256`, required | It binds the authorization code to the browser that started the sign-in. | *Advanced* → *Advanced settings* |
| Valid redirect URIs | `http://localhost:5173/auth/callback`, `http://localhost:3000/auth/callback` and `http://localhost:4173/auth/callback` only | The exact sign-in return address of the web app on a developer machine: the development server, the built app and the server of its end-to-end tests. No wildcard. Production replaces them ([Client of the web app in production](#client-of-the-web-app-in-production)). | *Settings* → *Access settings* |
| Valid post logout redirect URIs | the same three origins, with the path `/auth/signed-out` | The only address a sign-out returns to. | same place |
| Web origins | none | The browser never calls Keycloak with a script, so no origin needs the cross-origin headers. | same place |
| Default client scopes | `profile`, `email` and `roles`, with the other defaults of the realm | The API requires their claims ([Tokens accepted by the API](#tokens-accepted-by-the-api)). | *Client scopes* |
| Optional client scope `offline_access` | assigned | The client asks for an offline session, so that its refresh token outlives the browser session. | *Client scopes* |
| Front channel logout | off, no URL | The web app does not listen to a sign-out started elsewhere. It notices an ended session when it renews its access token. | *Settings* → *Logout settings* |
| Backchannel logout URL | none | same reason | same place |

### Account self-service

An account changes its profile, changes its password and deletes itself on the pages of Keycloak.
A client opens them with the parameter `kc_action` of the authorization request
(`UPDATE_PROFILE`, `UPDATE_PASSWORD`, `delete_account`).

| Setting | Value | Why | Console |
|---|---|---|---|
| Edit username | on | A rename is refused otherwise (`error-user-attribute-read-only`). | *Realm settings* → *Login* → *Edit username* |
| User registration | on | Accounts are created by their owner. | *Realm settings* → *Login* → *User registration* |
| Required action "Delete Account" (`delete_account`) | enabled | With the action off, Keycloak returns to the client with `kc_action_status=error` and deletes nothing. | *Authentication* → *Required actions* |
| Client role `delete-account` of the client `account` | composite of the default role | Without the role, the deletion stops on an error page of Keycloak and never returns to the client. As a composite of the default role it also reaches the accounts that already exist. | *Realm settings* → *User registration* → *Default roles* → *Assign role* → *Filter by clients* |

Keycloak asks for the password again before the deletion when the last sign-in is not recent. After
a confirmed deletion it shows its own page "User deleted successfully" and does not return to the
client. The refresh token of the deleted account is then refused with 400 `invalid_grant`.

### Synchronization of user names

| Setting | Value | Why | Console |
|---|---|---|---|
| Save user events | on, with `UPDATE_PROFILE` and `DELETE_ACCOUNT` among the saved types | The API reads these events to learn of a rename or a deletion made outside its own requests. | *Realm settings* → *Events* → *User events settings* |
| Save admin events | on | Same, for a change made by an administrator. | *Realm settings* → *Events* → *Admin events settings* |
| Event expiration | one day or more | The catch-up reads the events of the previous day. | *Realm settings* → *Events* → *User events settings* |
| Client `plantaludum-sync` | confidential, *Service accounts roles* only | The API authenticates with the client credentials grant. | *Clients* → `plantaludum-sync` → *Settings* |
| Service account roles | `view-users` and `view-events` of `realm-management`, nothing else | Read-only: the API never writes to Keycloak. | *Clients* → `plantaludum-sync` → *Service accounts roles* |

### Pages

| Setting | Value | Why | Console |
|---|---|---|---|
| Login theme | `keycloak-plantaludum-theme` | Pages of the product. The theme must be installed on the server ([Installing a theme file](#installing-a-theme-file)), or Keycloak falls back to its own pages. | *Realm settings* → *Themes* |
| Internationalization | on | With it off, Keycloak shows every page in the default language, whatever the browser asks for and whatever the theme translates. | *Realm settings* → *Localization* → *Locales* |
| Supported locales | `en` and `fr` | The languages the theme is translated in. Keycloak shows a page in the language the user picked on a page, else in the first supported language of the `Accept-Language` header of the browser. | same place |
| Default locale | `en` | The language of a browser that prefers neither English nor French. | same place |

A client has nothing to send for the language: the browser states it. The theme adds a language
menu to every page, and Keycloak keeps the choice in a cookie for the following pages.

### Installing a theme file

The theme is one file, built from the `keycloak-theme` repository with `npm ci`, then
`npm run build-keycloak-theme`. `npm ci` needs a GitHub token that reads packages, in
`GITHUB_PACKAGES_TOKEN`: the README of that repository says how to get it. The build writes two
files to `dist_keycloak/`. The one for Keycloak 26 is
`keycloak-theme-for-kc-all-other-versions.jar`.

1. Copy that file to `/opt/keycloak/providers/` of the server under the name
   `keycloak-plantaludum-theme.jar`, in place of the previous one. In development this folder is
   `dev/themes/`.
2. Restart Keycloak. Keycloak reads the folder at startup only. A server started with
   `--optimized` needs `kc.sh build` before the restart.
3. Open the login page and check that it shows the new pages. A browser can keep the previous
   styles in its cache: reload without the cache when the page looks unchanged.

Keep the previous file until the check is done. To go back, put it in the folder again and restart.

## Secrets

Nothing secret is in the repository. A server needs:

| Secret | Where it comes from | Where it goes |
|---|---|---|
| Administrator account of Keycloak | chosen at the first start | `KEYCLOAK_ADMIN` and `KEYCLOAK_ADMIN_PASSWORD` of the Keycloak container (`dev/.env` in development) |
| Database password of Keycloak | chosen with the database | `KC_DB_PASSWORD` of the Keycloak container |
| Secret of `plantaludum-sync` | generated by Keycloak at import | `KEYCLOAK_SYNC_CLIENT_SECRET` of the API (`api/.env` in development, `/etc/plantaludum/api.env` in production) |
| Secret of `plantaludum-web` | generated by Keycloak at import, or when `dev/keycloak-dev-setup.sh` creates the client | `KEYCLOAK_CLIENT_SECRET` of the web app (`app/.env` of the `web` repository in development, `/etc/plantaludum/web.env` in production) |
| Signing keys of the realm | generated by Keycloak at import | stay in the database of Keycloak |

To read the secret of the sync client: *Clients* → `plantaludum-sync` → *Credentials* →
*Client Secret*. *Regenerate* replaces it, and the API then needs the new value. The API starts
without it and logs a warning: see [keycloak-profile-sync.md](keycloak-profile-sync.md).

To read the secret of the web client: *Clients* → `plantaludum-web` → *Credentials* →
*Client Secret*. *Regenerate* replaces it, and the web app then needs the new value: until it has
it, nobody can sign in from the web app, and the open sessions end when their access token
expires.

Two instances that import the same file have different keys and different client secrets. A token
or a secret of one is never valid on the other.

## Production

**Order: the realm first, then the release of a client that uses a new setting.** A client that
opens the account deletion on a realm where it is not configured leaves its user on an error page
of Keycloak. An older client is not affected by a setting it does not use.

### New production server

The [production stack](deployment/architecture.md) does the first two steps by itself: its
Keycloak image holds the login theme, and it imports `dev/keycloak/plantaludum-realm.json` at its
first start. [First deployment](deployment/first-deployment.md#7-realm-settings) gives the
commands of the steps that remain.

1. Install the login theme on the server ([Installing a theme file](#installing-a-theme-file)).
   *Done by the Keycloak image of the stack.*
2. Copy `dev/keycloak/plantaludum-realm.json` to `/opt/keycloak/data/import/` and start Keycloak
   with `--import-realm`, or import the file in the console (*Create realm* → *Resource file*).
   *Done by the stack.*
3. Read the secret of `plantaludum-sync` in the console and give it to the API
   (`KEYCLOAK_SYNC_CLIENT_SECRET` in `/etc/plantaludum/api.env`). The stack sets
   `KEYCLOAK_BASE_URL` itself.
4. Give the client `plantaludum-web` the addresses of the web app in production, read its
   secret in the console and give it to the web app (`KEYCLOAK_CLIENT_SECRET` in
   `/etc/plantaludum/web.env`): [Client of the web app in production](#client-of-the-web-app-in-production).
5. Set what depends on the server and is not in the file, or differs from development:
   - *Realm settings* → *General* → *Require SSL*: `external requests` at least. The file has this value.
   - *Realm settings* → *Email*: the mail service of the stack, host `mail`, port `587`, sender
     `no-reply@plantaludum.org`, without encryption or authentication
     ([Outgoing mail](deployment/mail.md#settings-of-the-two-senders)). Password reset needs it.
     The file has none.
   - *Realm settings* → *Login* → *Verify email*: off in the file. Turn it on once mail works.
   - *Realm settings* → *Security defenses* → *Brute force detection*: off in the file.
   - Realm `master`: replace the first administrator, which is temporary, by a personal account.
6. Check the server with the [verification](#verification) below.

#### Client of the web app in production

The web app is served on one origin, `https://plantaludum.org` (`WEB_HOSTNAME` of the stack). The
name `www.plantaludum.org` only redirects to it and is never a return address.

In *Clients* → `plantaludum-web` → *Settings* → *Access settings*:

| Setting | Value in production |
| --- | --- |
| Valid redirect URIs | `https://plantaludum.org/auth/callback` only. Remove the three loopback addresses |
| Valid post logout redirect URIs | `https://plantaludum.org/auth/signed-out` only. Remove the three loopback addresses |
| Web origins | none, as in the file |

Save. Then *Credentials* → *Client Secret*: copy the value to `KEYCLOAK_CLIENT_SECRET` of
`/etc/plantaludum/web.env` on the machine, and apply it with `deploy/stack.sh up -d`
([Configuration](deployment/configuration.md#webenv)). The other settings of the client are
those of the file.

Until both are done, the web app serves guests: a sign-in comes back with an error of Keycloak
about the return address, or the exchange of the code is refused for a wrong secret.

#### What the file holds for each client

The file was reviewed for values that are valid in development only. With one exception, it holds
no address of a development machine: no `localhost`, no port, no `http://` address.

The exception is the client `plantaludum-web`. Its addresses are loopback addresses
(`http://localhost:...`), so that an empty development server serves the web app without a manual
step other than the secret. On a production server they are harmless: they are exact addresses of
a confidential client, they lead to the machine of the person who signs in, and nothing can be
done with them without the secret. Step 4 replaces them by the addresses of the web app in
production.

| Client | Redirect addresses and web origins in the file | In production |
| --- | --- | --- |
| `plantaludum-mobile` | Redirect `org.plantaludum.mobileapp:/oauth2redirect`, the scheme of the application. Web origins `/*` | Valid as it is: the address belongs to the application, not to a server |
| `plantaludum-web` | Redirect `http://localhost:5173/auth/callback`, `http://localhost:3000/auth/callback` and `http://localhost:4173/auth/callback`. Post logout redirect: the same origins, path `/auth/signed-out`. No web origin. Its secret is not in the file | Replace the three redirect addresses by `https://plantaludum.org/auth/callback` and the three post logout addresses by `https://plantaludum.org/auth/signed-out`. Keycloak generates the secret at the import: read it in the console and write it in `web.env` (step 4) |
| `plantaludum-sync` | None: a service account, without a browser flow. Its secret is not in the file | Keycloak generates the secret at the import. Read it in the console (step 3) |
| `account`, `account-console` | Relative: `/realms/plantaludum/account/*`, root `${authBaseUrl}` | Follow the public name of Keycloak (`KC_HOSTNAME`) |
| `security-admin-console` | Relative: `/admin/plantaludum/console/*`, root `${authAdminUrl}`, web origins `+` | Follow the address of the console (`KC_HOSTNAME_ADMIN`), which is the loopback port of the machine |
| `admin-cli`, `broker`, `realm-management` | None | Nothing to set |

The file holds no user besides the service account of `plantaludum-sync`, and no identity
provider.

### Existing production server

The import does not change an existing realm, and the partial import of the console does not
carry realm settings. Apply each difference by hand in the console, with the tables above as the
checklist. For the account deletion:

1. *Authentication* → *Required actions* → turn "Delete Account" on.
2. *Realm settings* → *User registration* → *Default roles* → *Assign role* → *Filter by clients*
   → `delete-account` of the client `account`.

Both steps are safe to repeat.

For the page languages:

1. Install the theme file that holds the translations
   ([Installing a theme file](#installing-a-theme-file)). The settings below work without it, with
   the pages of the previous theme file.
2. *Realm settings* → *Localization* → *Locales* → turn *Internationalization* on.
3. *Supported locales*: keep `English` and `French` only.
4. *Default locale*: `English`. Save.

To go back, turn *Internationalization* off: every page is in English again.

For the client of the web app, on a realm that was imported before the file held it. Do it
before the deployment that brings the web app
([Add the web app to a running stack](deployment/first-deployment.md#add-the-web-app-to-a-running-stack)):

1. *Clients* → *Create client*: type `OpenID Connect`, client ID `plantaludum-web`.
2. *Capability config*: turn *Client authentication* on, keep *Standard flow* and turn every other
   flow off.
3. *Login settings*: *Valid redirect URIs* `https://plantaludum.org/auth/callback`, *Valid post
   logout redirect URIs* `https://plantaludum.org/auth/signed-out`, *Web origins* empty. Save.
4. *Advanced* → *Advanced settings* → *Proof Key for Code Exchange Code Challenge Method*: `S256`.
   Save.
5. *Settings* → *Logout settings*: turn *Front channel logout* off. Save.
6. *Client scopes*: check that `profile`, `email` and `roles` are *Default* and `offline_access`
   is *Optional*. A new client gets them from the realm.
7. *Credentials* → *Client Secret*: write the value in `KEYCLOAK_CLIENT_SECRET` of
   `/etc/plantaludum/web.env`.

Compare the result with the table of [Client `plantaludum-web`](#client-plantaludum-web). To go
back, delete the client: nobody can sign in from the web app any more, and no other client is
affected.

## Verification

On any server, with a test account:

1. Register through the client `plantaludum-mobile`. The access token carries `USER` in `roles`,
   and `delete-account` in `resource_access.account.roles`.
2. Open the authorization request with `kc_action=UPDATE_PROFILE` and change the user name.
   Keycloak returns with `kc_action_status=success` and a code, and the new ID token carries the
   new name.
3. Open it with `kc_action=delete_account`. The confirmation page is shown. Cancelling returns
   with `kc_action_status=cancelled`.
4. Confirm the deletion. Keycloak shows "User deleted successfully". A refresh with the token of
   the account answers 400.
5. Open the login page with a browser that prefers French, then with one that prefers neither
   French nor English. The first page is in French, the second in English. With `curl`, the header
   `Accept-Language: fr`, then `Accept-Language: de`, gives `<html lang="fr">`, then `lang="en"`.
6. Check the sync client with section 6 of [keycloak-profile-sync.md](keycloak-profile-sync.md):
   the three read requests answer 200.
7. Open the web app, follow "Create an account" and register. The web app shows the page again
   with the user name of the new account, which proves that the API accepted the token of the
   client `plantaludum-web`. Choose "Sign out", then "Sign in": the login page asks for the
   credentials again.
8. Open the authorization request of `plantaludum-web` with a `redirect_uri` that is not one of
   its addresses. Keycloak shows an error page and redirects nowhere. A token request for the
   client without its secret answers 401.

## Changing the configuration

The dev realm is the source of the file. To change a setting:

1. Change it in the console of the dev Keycloak (<http://localhost:8095/admin/>, realm
   `plantaludum`).
2. Produce the file again:
   ```bash
   dev/keycloak-export.sh
   ```
3. Read `git diff dev/keycloak/plantaludum-realm.json`. It must show the setting you changed and
   nothing you did not intend. Add the setting to the tables above when the API or a client
   relies on it.
4. When a realm created from an older file must get the setting too, add it to
   `dev/keycloak-dev-setup.sh`, idempotently.
5. Apply it to production by hand before releasing what needs it.

The script calls the partial export of the administration API, which leaves the accounts out and
masks the secrets. It then removes the masked secret of each client, the key providers, the
client `plantaludum-dev-cli` with its roles, and every field of the service account except its
roles. It needs the container `plantaludum-keycloak` running and `python3` on the host.

A dev realm that holds a test setting you do not want in the file must be cleaned before the
export: the script exports what the realm holds.
