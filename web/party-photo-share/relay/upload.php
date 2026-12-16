<?php
// Party Photo Share HTTPS relay v001 - upload endpoint (party phone -> IONOS).
// POST upload.php?p=<party>&f=<folderKey>&id=<photoId>&v=preview|full   body = raw image bytes
// Headers: X-Sync-Token (same token as update.php), X-Photo-Name, X-Folder-Name (URL-encoded), X-Taken-At (ms)
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';
ppsr_common_headers();

if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') {
    header('Allow: POST');
    ppsr_json(405, ['ok' => false, 'error' => 'method_not_allowed']);
}
ppsr_require_token();
if (!ppsr_rate_ok('upload', 1200, 600)) {
    ppsr_json(429, ['ok' => false, 'error' => 'rate_limited']);
}
$s = ppsr_settings();
$ctype = strtolower((string)($_SERVER['CONTENT_TYPE'] ?? ''));
if (strpos($ctype, 'image/') !== 0 && strpos($ctype, 'application/octet-stream') !== 0) {
    ppsr_json(415, ['ok' => false, 'error' => 'send_raw_image_bytes']);
}
$party = $_GET['p'] ?? '';
$folder = $_GET['f'] ?? '';
$id = $_GET['id'] ?? '';
$v = $_GET['v'] ?? '';
if (!ppsr_valid(PPSR_PARTY_RE, $party) || !ppsr_valid(PPSR_FOLDER_RE, $folder) || !ppsr_valid(PPSR_PHOTO_RE, $id) || ($v !== 'preview' && $v !== 'full')) {
    ppsr_json(400, ['ok' => false, 'error' => 'bad_request']);
}
$max = $v === 'preview' ? $s['max_preview_bytes'] : $s['max_full_bytes'];
$len = (int)($_SERVER['CONTENT_LENGTH'] ?? 0);
if ($len > $max) {
    ppsr_json(413, ['ok' => false, 'error' => 'too_large']);
}
$bytes = file_get_contents('php://input', false, null, 0, $max + 1);
if ($bytes === false || strlen($bytes) === 0) {
    ppsr_json(400, ['ok' => false, 'error' => 'empty_body']);
}
if (strlen($bytes) > $max) {
    ppsr_json(413, ['ok' => false, 'error' => 'too_large']);
}
$mime = ppsr_sniff($bytes);
if ($mime === null || ($v === 'preview' && $mime !== 'image/jpeg') || !isset(PPSR_FULL_TYPES[$mime])) {
    ppsr_json(415, ['ok' => false, 'error' => 'unsupported_image']);
}

$folderName = ppsr_clean_text(rawurldecode((string)($_SERVER['HTTP_X_FOLDER_NAME'] ?? '')), 80);
ppsr_open_party($party, $folder, $folderName);
$dir = ppsr_folder_dir($party, $folder);
$metaPath = $dir . '/' . $id . '.json';
$pm = ppsr_read_json($metaPath);
if ($pm === null) {
    $count = count(glob($dir . '/*.json') ?: []);
    if ($count >= $s['max_photos_per_party']) {
        ppsr_json(507, ['ok' => false, 'error' => 'party_full']);
    }
    $taken = (int)($_SERVER['HTTP_X_TAKEN_AT'] ?? 0);
    $pm = [
        'id' => $id,
        'name' => ppsr_clean_text(rawurldecode((string)($_SERVER['HTTP_X_PHOTO_NAME'] ?? '')), 120) ?: ('IMG_' . $id . '.jpg'),
        'takenAt' => ($taken > 946684800000 && $taken < 4102444800000) ? $taken : (int)round(microtime(true) * 1000),
        'addedAt' => (int)round(microtime(true) * 1000),
        'hasPreview' => false,
        'hasFull' => false,
    ];
}
if ($v === 'preview') {
    $ok = ppsr_write_atomic($dir . '/' . $id . '.p.jpg', $bytes);
    $pm['hasPreview'] = $ok || $pm['hasPreview'];
} else {
    $ext = PPSR_FULL_TYPES[$mime];
    foreach (PPSR_FULL_TYPES as $e) {
        if ($e !== $ext && is_file($dir . '/' . $id . '.f.' . $e)) {
            @unlink($dir . '/' . $id . '.f.' . $e);
        }
    }
    $ok = ppsr_write_atomic($dir . '/' . $id . '.f.' . $ext, $bytes);
    if ($ok) {
        $pm['hasFull'] = true;
        $pm['fullMime'] = $mime;
        $pm['fullExt'] = $ext;
        $pm['fullBytes'] = strlen($bytes);
    }
}
if (!$ok || !ppsr_write_json($metaPath, $pm)) {
    ppsr_json(500, ['ok' => false, 'error' => 'write_failed']);
}
ppsr_maybe_auto_cleanup();
ppsr_json(200, ['ok' => true, 'id' => $id, 'v' => $v, 'bytes' => strlen($bytes), 'mime' => $mime]);
