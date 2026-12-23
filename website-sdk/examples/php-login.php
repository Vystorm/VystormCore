<?php
// Example: landing page that logs a Minecraft player in, then redirects without the token.
declare(strict_types=1);
require __DIR__ . '/../php/VystormSite.php';

use Vystorm\Site\FileNonceStore;
use Vystorm\Site\VystormSite;
use Vystorm\Site\VystormSiteException;

session_start(['cookie_secure' => true, 'cookie_httponly' => true, 'cookie_samesite' => 'Lax']);
try {
    $player = VystormSite::verify((string) ($_GET['vystorm'] ?? ''), 'shop', (string) getenv('VYSTORM_SECRET'),
        new FileNonceStore(__DIR__ . '/../../var/vystorm-nonces.json'));
    session_regenerate_id(true);
    $_SESSION['player'] = ['uuid' => $player['uuid'], 'name' => $player['name']];
    header('Location: /account.php');
} catch (VystormSiteException $e) {
    http_response_code(400);
    echo 'This link has expired or was already used. Type /site shop in game for a new one.';
}
