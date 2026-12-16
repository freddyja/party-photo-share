<?php
// Party Photo Share HTTPS relay v001 - serves one photo inline with its real MIME type.
// GET photo.php?p=<party>&f=<folderKey>&id=<photoId>&v=preview|full[&dl=1]
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';
ppsr_common_headers();

$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
if ($method !== 'GET' && $method !== 'HEAD') {
    header('Allow: GET, HEAD');
    ppsr_json(405, ['ok' => false, 'error' => 'method_not_allowed']);
}
if (!ppsr_rate_ok('photo', 3000, 60)) {
    header('Retry-After: 30');
    ppsr_json(429, ['ok' => false, 'error' => 'rate_limited']);
}
$party = $_GET['p'] ?? '';
$folder = $_GET['f'] ?? '';
$id = $_GET['id'] ?? '';
$v = $_GET['v'] ?? 'full';
if (!ppsr_valid(PPSR_PARTY_RE, $party) || !ppsr_valid(PPSR_FOLDER_RE, $folder) || !ppsr_valid(PPSR_PHOTO_RE, $id) || ($v !== 'preview' && $v !== 'full')) {
    ppsr_json(400, ['ok' => false, 'error' => 'bad_request']);
}
$dir = ppsr_folder_dir($party, $folder);
$pm = ppsr_read_json($dir . '/' . $id . '.json');
if ($pm === null || !empty($pm['hidden'])) {
    ppsr_json(404, ['ok' => false, 'error' => 'not_found']);
}
$path = null;
$mime = 'image/jpeg';
$ext = 'jpg';
if ($v === 'full' && !empty($pm['hasFull']) && isset($pm['fullExt']) && in_array($pm['fullExt'], PPSR_FULL_TYPES, true)) {
    $ext = $pm['fullExt'];
    $mime = (string)array_search($ext, PPSR_FULL_TYPES, true);
    $path = $dir . '/' . $id . '.f.' . $ext;
}
if ($path === null || !is_file($path)) {
    $path = $dir . '/' . $id . '.p.jpg'; // full not uploaded yet: serve the preview
    $mime = 'image/jpeg';
    $ext = 'jpg';
}
if (!is_file($path)) {
    ppsr_json(404, ['ok' => false, 'error' => 'not_found']);
}
$size = filesize($path);
$etag = '"' . sha1($path . '|' . $size . '|' . filemtime($path)) . '"';
header('ETag: ' . $etag);
if (isset($_SERVER['HTTP_IF_NONE_MATCH']) && trim((string)$_SERVER['HTTP_IF_NONE_MATCH']) === $etag) {
    http_response_code(304);
    exit;
}
$fname = ppsr_safe_filename((string)($pm['name'] ?? ''), $ext);
header('Content-Type: ' . $mime);
header('Content-Length: ' . $size);
header('Cache-Control: private, max-age=' . (strpos($path, '.p.jpg') !== false && $v === 'full' ? '30' : '86400'));
header('Content-Disposition: ' . (isset($_GET['dl']) && $_GET['dl'] === '1' ? 'attachment' : 'inline') . '; filename="' . $fname . '"');
if ($method === 'HEAD') {
    exit;
}
readfile($path);
