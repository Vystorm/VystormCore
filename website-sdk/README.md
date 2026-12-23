# Vystorm website handover

Players click a link in Minecraft and land on your website already known: you get their UUID and name (plus any
extra fields plugins add), encrypted, valid once, for two minutes. No account linking step, no codes to type.

This folder has small libraries for Node.js and PHP, two examples and the shared test vectors.

## Setup in five minutes

1. **Connect the site** (in game or console, needs `vystorm_core.admin`):

   ```
   /vadmin sites add shop https://shop.example.net/vystorm My Shop
   ```

   Core shows a secret key once (click it to copy). From the console, Core writes it to
   `plugins/vystorm_core/web/secret-shop.txt` instead, so it does not end up in the server log; delete that file after
   copying. Put it into your website's configuration, for example an
   environment variable `VYSTORM_SECRET`. Lost it? `/vadmin sites rotate shop` makes a new one; the old one keeps
   working for 150 seconds.

2. **Players open it** with `/site shop`, or a plugin calls `api.web().sites().open(player, "shop")`. They get a
   clickable chat link like `https://shop.example.net/vystorm?vystorm=vs1.shop.h....`. Minecraft asks once whether to
   open it.

3. **Your page reads the token** and logs the player in.

   Node.js:

   ```js
   import { verifyHandover, fileNonceStore } from './vystorm-site.mjs';

   const used = fileNonceStore('./vystorm-nonces.json');
   const player = verifyHandover(req.query.vystorm, { siteId: 'shop', secret: process.env.VYSTORM_SECRET, nonceStore: used });
   // player = { uuid, name, server, claims, ... }
   ```

   PHP:

   ```php
   require 'VystormSite.php';
   use Vystorm\Site\{VystormSite, FileNonceStore};

   $player = VystormSite::verify($_GET['vystorm'], 'shop', getenv('VYSTORM_SECRET'), new FileNonceStore('/var/lib/shop/vystorm-nonces.json'));
   ```

   On failure both throw, with a reason: `expired`, `malformed`, `bad-key`, `wrong-site` or `replayed`. Show a
   friendly "please click the link in game again" page for all of them.

4. **Done.** Map `uuid` to your user table and start a session. Then redirect to a URL without the token, so it does
   not stay in the browser history.

## What you get

```json
{"v":1,"site":"shop","server":"lobby-1","uuid":"…","name":"Steve","iat":1798027200,"exp":1798027320,"nonce":"…","claims":{"rank":"vip"}}
```

- `server` is the sending server's `player-handoff.server-id`, else its network name, else empty.
- `claims` are extra text fields from plugins (`WebSiteOpenEvent`, `api.web().sites().addClaims(...)`), 1 KB at most.

## Rules worth knowing

- The token works **once** and for **120 seconds** (plus 30 seconds clock skew). The nonce store enforces "once":
  `fileNonceStore` / `FileNonceStore` are fine for one machine. For several web servers, implement `claim(key, until)`
  on your database or Redis (return false if the key exists).
- Anyone who gets the link within those two minutes can use it once. Use it to recognise the player, not to approve
  payments or hand out rights without asking.
- Landing URLs must be `https://` (plain `http://` only for `localhost` while testing).

## Asking the server instead (online exchange)

If you prefer not to decrypt yourself, or you use post-quantum mode without ML-KEM on your web server, post the token
to the Minecraft server's web address:

```js
const { assertion, signature } = await exchangeHandover(token, { coreUrl: 'https://mc.example.net', siteId: 'shop', secret });
```

```php
$result = VystormSite::exchange('https://mc.example.net', $_GET['vystorm'], 'shop', getenv('VYSTORM_SECRET'));
```

The libraries check the answer's `mac` against your secret and read the player only from the checked text, so a
forged answer gives `forged`. `coreUrl` must be `https://` (plain `http://` only to localhost). The server answers each
handover once (a second try gives `replayed`). On Java 24+ it also signs the answer with
ML-DSA-65; the public key is at `GET /core/sites/public-key`. This needs Core's web platform switched on (`web.enabled`).

## Running commands on the server

The server admin releases a command for your site once:

```
/vadmin sites commands shop add reward give {player} diamond {amount}
/vadmin sites commands shop queue reward on      # optional: wait for offline players, run when they join
```

Then your website (from its server, never from the browser: the secret must stay there) runs it:

```js
import { runCommand } from './vystorm-site.mjs';
const status = await runCommand({ coreUrl: 'https://mc.example.net', siteId: 'shop', secret: process.env.VYSTORM_SECRET,
  command: 'reward', player: 'Steve', values: { amount: '5' }, id: `order-${order.id}` });   // 'done' or 'queued'
```

```php
$status = VystormSite::runCommand('https://mc.example.net', 'shop', getenv('VYSTORM_SECRET'), 'reward', 'Steve', ['amount' => '5'], 'order-' . $orderId);
```

Your site never sends command text, only the name of a released command and one-word values (letters, digits,
`_ . : + -`, no leading sign). Use your order number as `id`: the server remembers each id for 30 days and answers a
repeat with the first result without running it again, so a retry after a timeout or a server restart never pays out
twice. A refused request does not use up its id. The admin can limit numbers: `{amount:1-64}`. Errors come back as
codes: `commands-off`, `unknown-command`, `busy`, `offline`, `bad-value`, `unknown-player`, `too-many`,
`unauthorized`, `forged`.

## Post-quantum mode (optional)

Mode `h` (the default) uses AES-256-GCM with a key derived from your secret; it is already safe against known quantum
attacks as long as the secret stays secret. Mode `q` adds an ML-KEM-768 key exchange, so a token recorded today stays
unreadable even if the secret leaks later:

1. On a web server with Node 24.7 or newer: `createKemKeyPair()`, keep `privateKey` secret.
2. `/vadmin sites kem shop <publicKey>` from the server console (the key is too long for chat; the Minecraft server
   needs Java 24+). `/vadmin sites list` shows whether post-quantum mode is really active.
3. Pass `kemPrivateKey: Buffer.from(privateKey, 'base64')` to `verifyHandover`.

The PHP library does not do mode `q` (PHP has no ML-KEM yet); use the online exchange there.

## Tests

```
node --test website-sdk/node
php website-sdk/php/tests/VystormSiteTest.php
```

Both read `test-vectors.json`, which Core's own tests produce (`HandoverVectorsTest`, regenerate with
`./gradlew test --tests '*HandoverVectorsTest*' -PvectorsUpdate=true`).
