<?php
// Run: php website-sdk/php/tests/VystormSiteTest.php   (exit code 0 = all passed)
declare(strict_types=1);

require __DIR__ . '/../VystormSite.php';

use Vystorm\Site\FileNonceStore;
use Vystorm\Site\MemoryNonceStore;
use Vystorm\Site\VystormSite;
use Vystorm\Site\VystormSiteException;

$vectors = json_decode(file_get_contents(__DIR__ . '/../../test-vectors.json'), true, 512, JSON_THROW_ON_ERROR);
$failed = 0;
$passed = 0;

function check(string $name, bool $ok, string $detail = ''): void {
    global $failed, $passed;
    if ($ok) { $passed++; echo "ok   $name\n"; }
    else { $failed++; echo "FAIL $name $detail\n"; }
}

function reason(callable $fn): string {
    try { $fn(); } catch (VystormSiteException $e) { return $e->reason; }
    return 'no error';
}

// valid vectors decode to the expected assertion
foreach ($vectors['h'] as $v) {
    $a = VystormSite::verify($v['token'], $v['site'], $v['secret'], new MemoryNonceStore(), $v['now']);
    $expected = json_decode($v['assertion'], true);
    check("vector {$v['name']}", $a == $expected, json_encode($a, JSON_UNESCAPED_UNICODE));
}

$v = $vectors['h'][0];
$parts = explode('.', $v['token']);
$parts[5] = substr($parts[5], 0, 5) . ($parts[5][5] === 'A' ? 'B' : 'A') . substr($parts[5], 6);
check('tampered -> bad-key', reason(fn() => VystormSite::verify(implode('.', $parts), $v['site'], $v['secret'], new MemoryNonceStore(), $v['now'])) === 'bad-key');
check('nonsense -> malformed', reason(fn() => VystormSite::verify('nonsense', $v['site'], $v['secret'], new MemoryNonceStore(), $v['now'])) === 'malformed');
check('mode x -> malformed', reason(fn() => VystormSite::verify(str_replace('.h.', '.x.', $v['token']), $v['site'], $v['secret'], new MemoryNonceStore(), $v['now'])) === 'malformed');
$exp = json_decode($v['assertion'], true)['exp'];
check('expired after exp + 30', reason(fn() => VystormSite::verify($v['token'], $v['site'], $v['secret'], new MemoryNonceStore(), $exp + 31)) === 'expired');
check('valid at exp + 30', reason(fn() => VystormSite::verify($v['token'], $v['site'], $v['secret'], new MemoryNonceStore(), $exp + 30)) === 'no error');
check('wrong site', reason(fn() => VystormSite::verify($v['token'], 'other', $v['secret'], new MemoryNonceStore(), $v['now'])) === 'wrong-site');
$other = rtrim(strtr(base64_encode(str_repeat("\x09", 32)), '+/', '-_'), '=');
check('wrong secret -> bad-key', reason(fn() => VystormSite::verify($v['token'], $v['site'], $other, new MemoryNonceStore(), $v['now'])) === 'bad-key');
check('rotation: [new, old] accepted', reason(fn() => VystormSite::verify($v['token'], $v['site'], [$other, $v['secret']], new MemoryNonceStore(), $v['now'])) === 'no error');

// replay
$store = new MemoryNonceStore();
VystormSite::verify($v['token'], $v['site'], $v['secret'], $store, $v['now']);
check('same token twice -> replayed', reason(fn() => VystormSite::verify($v['token'], $v['site'], $v['secret'], $store, $v['now'])) === 'replayed');

$file = tempnam(sys_get_temp_dir(), 'vystorm-nonces-');
unlink($file);
VystormSite::verify($v['token'], $v['site'], $v['secret'], new FileNonceStore($file), $v['now']);
check('file store survives a restart', reason(fn() => VystormSite::verify($v['token'], $v['site'], $v['secret'], new FileNonceStore($file), $v['now'])) === 'replayed');
@unlink($file);

// mode q is refused with a clear message
if (isset($vectors['q'])) {
    $q = $vectors['q'];
    try {
        VystormSite::verify($q['token'], $q['site'], $q['secret'], new MemoryNonceStore(), $q['now']);
        check('mode q refused', false, 'no exception');
    } catch (VystormSiteException $e) {
        check('mode q refused', $e->reason === 'bad-key' && str_contains($e->getMessage(), 'mode q needs the Node library or the online exchange'), $e->getMessage());
    }
}

// exchange auth matches Core
$e = $vectors['exchange'];
check('exchange auth', VystormSite::exchangeAuth($e['secret'], $e['site'], $e['time'], $e['token']) === $e['auth']);

// exchange answers are checked against the secret
$answer = ['assertion' => json_decode($e['canonical'], true), 'canonical' => $e['canonical'], 'mac' => $e['responseMac'], 'signature' => null];
$checked = VystormSite::checkExchangeAnswer($answer, $e['site'], $e['secret']);
check('exchange answer accepted', $checked['assertion'] == json_decode($e['canonical'], true));
$forged = $answer;
$forged['canonical'] = str_replace('Esoren_Test', 'Admin', $e['canonical']);
check('forged exchange answer -> forged', reason(fn() => VystormSite::checkExchangeAnswer($forged, $e['site'], $e['secret'])) === 'forged');
$noMac = $answer;
unset($noMac['mac']);
check('answer without mac -> forged', reason(fn() => VystormSite::checkExchangeAnswer($noMac, $e['site'], $e['secret'])) === 'forged');
check('answer for another site refused', in_array(reason(fn() => VystormSite::checkExchangeAnswer($answer, 'other', $e['secret'])), ['forged', 'wrong-site'], true));
try { VystormSite::checkCoreUrl('http://mc.example.net:8190'); check('plain http to another host refused', false); }
catch (\InvalidArgumentException $x) { check('plain http to another host refused', true); }
VystormSite::checkCoreUrl('http://localhost:8190');
VystormSite::checkCoreUrl('https://mc.example.net');
check('https and localhost allowed', true);

// website commands (Core 0.90.0)
$c = $vectors['command'];
check('command canonical values', VystormSite::canonicalValues($c['values']) === $c['canonicalValues']);
check('command auth', VystormSite::commandAuth($c['secret'], $c['site'], $c['time'], $c['id'], $c['command'], $c['player'], $c['values']) === $c['auth']);
check('command answer mac', VystormSite::commandResponseMac($c['secret'], $c['site'], $c['id'], $c['status']) === $c['responseMac']);
check('command answer accepted', VystormSite::checkCommandAnswer(['status' => 'done', 'mac' => $c['responseMac']], $c['site'], $c['id'], $c['secret']) === 'done');
check('forged command answer refused', reason(fn() => VystormSite::checkCommandAnswer(['status' => 'done', 'mac' => 'AAAA'], $c['site'], $c['id'], $c['secret'])) === 'forged');
check('command answer for another id refused', reason(fn() => VystormSite::checkCommandAnswer(['status' => 'done', 'mac' => $c['responseMac']], $c['site'], 'other', $c['secret'])) === 'forged');

echo "\n$passed passed, $failed failed\n";
exit($failed === 0 ? 0 : 1);
