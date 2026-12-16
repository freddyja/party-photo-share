<?php
// Party Photo Share redirect v002 - POST JSON (accepts local LAN targets and https://computingmadeeasy.org/party-photo-share/g/?p=<code>) from the Android app.
//   {"target":"http://192.168.1.20:8080/","folderName":"Birthday"}   -> sets the redirect target
//   {"clear":true}                                                  -> clears it (sharing stopped)
// Auth: X-Sync-Token header (or JSON "token"), compared with hash_equals against config.php.
declare(strict_types=1);
require __DIR__ . '/lib-v002.php';

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
header('X-Robots-Tag: noindex, nofollow');

function pps_respond($code, array $body)
{
    http_response_code($code);
    echo json_encode($body, JSON_UNESCAPED_SLASHES);
    exit;
}

if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') {
    header('Allow: POST');
    pps_respond(405, ['ok' => false, 'error' => 'method_not_allowed']);
}

$cfg = pps_load_config();
if ($cfg === null) {
    pps_respond(503, ['ok' => false, 'error' => 'not_configured']);
}

$raw = file_get_contents('php://input', false, null, 0, 4097);
if ($raw === false || strlen($raw) > 4096) {
    pps_respond(413, ['ok' => false, 'error' => 'payload_too_large']);
}
$data = json_decode($raw, true);
if (!is_array($data)) {
    pps_respond(400, ['ok' => false, 'error' => 'invalid_json']);
}

$supplied = '';
if (isset($_SERVER['HTTP_X_SYNC_TOKEN']) && is_string($_SERVER['HTTP_X_SYNC_TOKEN'])) {
    $supplied = $_SERVER['HTTP_X_SYNC_TOKEN'];
} elseif (isset($data['token']) && is_string($data['token'])) {
    $supplied = $data['token'];
}
if ($supplied === '' || !hash_equals($cfg['sync_token'], $supplied)) {
    usleep(400000); // slow down guessing
    pps_respond(401, ['ok' => false, 'error' => 'unauthorized']);
}

if (isset($data['clear']) && $data['clear'] === true) {
    if (is_file(PPS_TARGET_FILE) && !@unlink(PPS_TARGET_FILE)) {
        pps_respond(500, ['ok' => false, 'error' => 'clear_failed']);
    }
    pps_respond(200, ['ok' => true, 'cleared' => true]);
}

$target = $data['target'] ?? null;
if (pps_parse_target_v002($target) === null) {
    pps_respond(422, ['ok' => false, 'error' => 'invalid_target']);
}

$record = [
    'target' => $target,
    'folderName' => pps_clean_folder_name($data['folderName'] ?? ''),
    'updatedAt' => gmdate('c'),
];
if (!pps_write_json_atomic(PPS_TARGET_FILE, $record)) {
    pps_respond(500, ['ok' => false, 'error' => 'write_failed']);
}
pps_respond(200, ['ok' => true, 'target' => $record['target'], 'updatedAt' => $record['updatedAt']]);
