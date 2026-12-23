<?php
// Vystorm website handover for PHP 8.1+ (needs the openssl extension). No dependencies. MIT.
// VystormSite::verify() opens the ?vystorm= token offline (mode h); VystormSite::exchange() asks the server.
declare(strict_types=1);

namespace Vystorm\Site;

final class VystormSiteException extends \RuntimeException
{
    /** expired, malformed, bad-key, wrong-site, replayed, unauthorized, forged or unavailable */
    public readonly string $reason;

    public function __construct(string $reason, string $message = '')
    {
        $this->reason = $reason;
        parent::__construct('Vystorm handover rejected: ' . ($message === '' ? $reason : $message));
    }
}

/** Remembers used handovers. claim() returns false when the key was used before. */
interface NonceStore
{
    public function claim(string $key, int $until): bool;
}

/** Used handovers for one request only: tests and long-running PHP servers. */
final class MemoryNonceStore implements NonceStore
{
    private array $used = [];

    public function claim(string $key, int $until): bool
    {
        $now = time();
        $this->used = array_filter($this->used, fn(int $t) => $t >= $now);
        if (isset($this->used[$key])) return false;
        $this->used[$key] = $until;
        return true;
    }
}

/** Used handovers in a JSON file with a file lock, safe for several PHP workers on one machine. */
final class FileNonceStore implements NonceStore
{
    public function __construct(private readonly string $path) {}

    public function claim(string $key, int $until): bool
    {
        $h = fopen($this->path, 'c+');
        if ($h === false) throw new \RuntimeException('cannot open ' . $this->path);
        @chmod($this->path, 0600);
        try {
            flock($h, LOCK_EX);
            $text = stream_get_contents($h);
            $used = $text === '' || $text === false ? [] : (json_decode($text, true) ?: []);
            $now = time();
            $used = array_filter($used, fn($t) => is_int($t) && $t >= $now);
            if (isset($used[$key])) return false;
            $used[$key] = $until;
            ftruncate($h, 0);
            rewind($h);
            fwrite($h, json_encode($used));
            fflush($h);
            return true;
        } finally {
            flock($h, LOCK_UN);
            fclose($h);
        }
    }
}

final class VystormSite
{
    private const SALT = 'vystorm-site-v1';
    private const SKEW = 30;

    /**
     * Opens a handover token (the `vystorm` query parameter) and returns the assertion:
     * ['v', 'site', 'server', 'uuid', 'name', 'iat', 'exp', 'nonce', 'claims'].
     *
     * @param string|string[] $secret the secret key (base64url); during a rotation pass [new, old]
     * @throws VystormSiteException with ->reason expired, malformed, bad-key, wrong-site or replayed
     */
    public static function verify(string $token, string $siteId, string|array $secret, NonceStore $store, ?int $now = null): array
    {
        $now ??= time();
        $p = explode('.', $token);
        if (count($p) !== 6 || $p[0] !== 'vs1' || ($p[2] !== 'h' && $p[2] !== 'q')) throw new VystormSiteException('malformed');
        if ($p[1] !== $siteId) throw new VystormSiteException('wrong-site');
        if (($p[2] === 'q') === ($p[3] === '-')) throw new VystormSiteException('malformed');
        if ($p[2] === 'q') throw new VystormSiteException('bad-key', 'mode q needs the Node library or the online exchange');
        $nonce = self::b64($p[4]);
        $data = self::b64($p[5]);
        if (strlen($nonce) !== 12 || strlen($data) < 16) throw new VystormSiteException('malformed');
        $aad = implode('.', array_slice($p, 0, 4));
        $plain = false;
        foreach ((array) $secret as $s) {
            if (!is_string($s) || $s === '') continue;
            $key = hash_hkdf('sha256', self::b64(trim($s)), 32, $siteId, self::SALT);
            $plain = openssl_decrypt(substr($data, 0, -16), 'aes-256-gcm', $key, OPENSSL_RAW_DATA, $nonce, substr($data, -16), $aad);
            if ($plain !== false) break;
        }
        if ($plain === false) throw new VystormSiteException('bad-key');
        $a = json_decode($plain, true);
        if (!is_array($a) || ($a['v'] ?? null) !== 1 || !is_string($a['nonce'] ?? null) || !is_int($a['exp'] ?? null) || !is_int($a['iat'] ?? null))
            throw new VystormSiteException('malformed');
        if (($a['site'] ?? null) !== $siteId) throw new VystormSiteException('wrong-site');
        if ($now > $a['exp'] + self::SKEW || $a['iat'] > $now + self::SKEW) throw new VystormSiteException('expired');
        if (!$store->claim($a['site'] . ':' . $a['nonce'], $a['exp'] + self::SKEW)) throw new VystormSiteException('replayed');
        return $a;
    }

    /** The `auth` field of an exchange request (HMAC-SHA256 with the secret key). */
    public static function exchangeAuth(string $secret, string $siteId, int $time, string $token): string
    {
        $mac = hash_hmac('sha256', "POST\n/core/sites/exchange\n$siteId\n$time\n$token", self::b64(trim($secret)), true);
        return rtrim(strtr(base64_encode($mac), '+/', '-_'), '=');
    }

    /**
     * Asks the Minecraft server who the token belongs to (every mode). The answer is checked against the secret key.
     * Returns ['assertion' => [...], 'canonical' => '...', 'signature' => '...' or null].
     *
     * @param string $coreUrl the server's web address (Core's web.public-url), https:// (http only for localhost)
     * @param string|string[] $secret during a rotation pass [new, old]
     * @throws VystormSiteException
     */
    public static function exchange(string $coreUrl, string $token, string $siteId, string|array $secret): array
    {
        self::checkCoreUrl($coreUrl);
        $secrets = array_values(array_filter((array) $secret, fn($s) => is_string($s) && $s !== ''));
        $time = time();
        $body = json_encode(['site' => $siteId, 'time' => $time, 'token' => $token,
            'auth' => self::exchangeAuth($secrets[0] ?? '', $siteId, $time, $token)]);
        $context = stream_context_create(['http' => [
            'method' => 'POST', 'header' => "Content-Type: application/json\r\n", 'content' => $body,
            'timeout' => 10, 'ignore_errors' => true]]);
        $answer = @file_get_contents(rtrim($coreUrl, '/') . '/core/sites/exchange', false, $context);
        $status = 0;
        foreach ($http_response_header ?? [] as $line) {
            if (preg_match('#^HTTP/\S+\s+(\d{3})#', $line, $m)) $status = (int) $m[1];
        }
        if ($answer === false || $status === 0) throw new VystormSiteException('unavailable');
        if ($status !== 200) {
            $reason = [409 => 'replayed', 410 => 'expired', 403 => 'wrong-site', 401 => 'unauthorized', 400 => 'bad-key'][$status] ?? 'unavailable';
            throw new VystormSiteException($reason, "server answered $status");
        }
        $decoded = json_decode($answer, true);
        if (!is_array($decoded)) throw new VystormSiteException('forged', 'answer is not JSON');
        return self::checkExchangeAnswer($decoded, $siteId, $secrets);
    }

    /** Checks an exchange answer's mac against the secret; the assertion is parsed from the checked text only. */
    public static function checkExchangeAnswer(array $answer, string $siteId, string|array $secret): array
    {
        $canonical = $answer['canonical'] ?? null;
        $mac = $answer['mac'] ?? null;
        if (!is_string($canonical) || !is_string($mac)) throw new VystormSiteException('forged', 'answer without mac');
        $ok = false;
        foreach ((array) $secret as $s) {
            if (!is_string($s) || $s === '') continue;
            $want = rtrim(strtr(base64_encode(hash_hmac('sha256', "vystorm-exchange-response\n" . $canonical, self::b64(trim($s)), true)), '+/', '-_'), '=');
            if (hash_equals($want, $mac)) { $ok = true; break; }
        }
        if (!$ok) throw new VystormSiteException('forged', 'answer not made with this site secret');
        $assertion = json_decode($canonical, true);
        if (!is_array($assertion)) throw new VystormSiteException('forged', 'canonical is not JSON');
        if (($assertion['site'] ?? null) !== $siteId) throw new VystormSiteException('wrong-site');
        return ['assertion' => $assertion, 'canonical' => $canonical, 'signature' => $answer['signature'] ?? null];
    }

    // ---- website commands (Core 0.90.0) -------------------------------------------------------------------------

    /** `key=value` pairs sorted by key, joined with `&` (the values part of the signed text). */
    public static function canonicalValues(array $values): string
    {
        ksort($values, SORT_STRING);
        $out = [];
        foreach ($values as $k => $v) $out[] = $k . '=' . $v;
        return implode('&', $out);
    }

    /** The `auth` field of a command request (HMAC-SHA256 with the site secret). */
    public static function commandAuth(string $secret, string $siteId, int $time, string $id, string $command, string $player, array $values): string
    {
        $text = "POST\n/core/sites/command\n$siteId\n$time\n$id\n$command\n$player\n" . self::canonicalValues($values);
        return rtrim(strtr(base64_encode(hash_hmac('sha256', $text, self::b64(trim($secret)), true)), '+/', '-_'), '=');
    }

    /** The `mac` of a command answer. */
    public static function commandResponseMac(string $secret, string $siteId, string $id, string $status): string
    {
        return rtrim(strtr(base64_encode(hash_hmac('sha256', "vystorm-command-response\n$siteId\n$id\n$status", self::b64(trim($secret)), true)), '+/', '-_'), '=');
    }

    /**
     * Asks the Minecraft server to run a command template the admin released for this site
     * (/vadmin sites commands <site> add <name> <command>). $values fill the template's {name} places (one word each:
     * letters, digits, _ . : + -). $id is your own unique id for this request (an order number); it never runs twice.
     * Returns 'done' (ran now) or 'queued' (runs when the player joins).
     *
     * @param string|string[] $secret during a rotation pass [new, old]
     * @throws VystormSiteException with the server's reason (unauthorized, commands-off, unknown-command, used, offline, bad-value, unknown-player, too-many, forged)
     */
    public static function runCommand(string $coreUrl, string $siteId, string|array $secret, string $command, string $player,
                                      array $values = [], ?string $id = null): string
    {
        self::checkCoreUrl($coreUrl);
        $values = array_map(fn($v) => is_bool($v) ? ($v ? 'true' : 'false') : (string) $v, $values);   // signed and sent as the same text
        $secrets = array_values(array_filter((array) $secret, fn($s) => is_string($s) && $s !== ''));
        $id ??= bin2hex(random_bytes(16));
        $time = time();
        $body = json_encode(['site' => $siteId, 'time' => $time, 'id' => $id, 'command' => $command, 'player' => $player,
            'values' => (object) $values, 'auth' => self::commandAuth($secrets[0] ?? '', $siteId, $time, $id, $command, $player, $values)]);
        $context = stream_context_create(['http' => [
            'method' => 'POST', 'header' => "Content-Type: application/json\r\n", 'content' => $body,
            'timeout' => 10, 'ignore_errors' => true]]);
        $answer = @file_get_contents(rtrim($coreUrl, '/') . '/core/sites/command', false, $context);
        $status = 0;
        foreach ($http_response_header ?? [] as $line) {
            if (preg_match('#^HTTP/\S+\s+(\d{3})#', $line, $m)) $status = (int) $m[1];
        }
        if ($answer === false || $status === 0) throw new VystormSiteException('unavailable');
        $decoded = json_decode($answer, true);
        if ($status !== 200) throw new VystormSiteException(is_array($decoded) && is_string($decoded['error'] ?? null) ? $decoded['error'] : 'unavailable', "server answered $status");
        if (!is_array($decoded)) throw new VystormSiteException('forged', 'answer is not JSON');
        return self::checkCommandAnswer($decoded, $siteId, $id, $secrets);
    }

    /** Checks a command answer's mac against the secret; returns its status ('done' or 'queued'). */
    public static function checkCommandAnswer(array $answer, string $siteId, string $id, string|array $secret): string
    {
        $status = $answer['status'] ?? null;
        $mac = $answer['mac'] ?? null;
        if (!is_string($status) || !is_string($mac)) throw new VystormSiteException('forged', 'answer without mac');
        foreach ((array) $secret as $s) {
            if (is_string($s) && $s !== '' && hash_equals(self::commandResponseMac($s, $siteId, $id, $status), $mac)) return $status;
        }
        throw new VystormSiteException('forged', 'answer not made with this site secret');
    }

    /** Plain http only to this machine; anything else must be https (the answer signs players in). */
    public static function checkCoreUrl(string $coreUrl): void
    {
        $scheme = strtolower((string) parse_url($coreUrl, PHP_URL_SCHEME));
        $host = strtolower((string) parse_url($coreUrl, PHP_URL_HOST));
        $local = in_array($host, ['localhost', '127.0.0.1', '[::1]', '::1'], true);
        if ($scheme !== 'https' && !($scheme === 'http' && $local))
            throw new \InvalidArgumentException('coreUrl must be https:// (http only for localhost)');
    }

    private static function b64(string $text): string
    {
        if (!preg_match('/^[A-Za-z0-9_-]*$/', $text)) throw new VystormSiteException('malformed');
        $raw = base64_decode(strtr($text, '-_', '+/'), true);
        if ($raw === false) throw new VystormSiteException('malformed');
        return $raw;
    }
}
