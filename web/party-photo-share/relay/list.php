<?php
// Party Photo Share HTTPS relay v001 - live listing for the guest gallery.
// GET list.php?p=<party>  -> same JSON shape as the phone's /api/photos (+ ended, live)
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';
ppsr_common_headers();

$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
if ($method !== 'GET' && $method !== 'HEAD') {
    header('Allow: GET, HEAD');
    ppsr_json(405, ['ok' => false, 'error' => 'method_not_allowed']);
}
if (!ppsr_rate_ok('list', 240, 60)) {
    header('Retry-After: 30');
    ppsr_json(429, ['ok' => false, 'error' => 'rate_limited']);
}
$party = $_GET['p'] ?? '';
if (!ppsr_valid(PPSR_PARTY_RE, $party)) {
    ppsr_json(400, ['ok' => false, 'error' => 'bad_party']);
}
$meta = ppsr_load_meta($party);
if ($meta === null || !ppsr_valid(PPSR_FOLDER_RE, $meta['folderKey'] ?? null)) {
    ppsr_json(404, ['ok' => false, 'error' => 'not_found']);
}
$folder = $meta['folderKey'];
$photos = [];
foreach (glob(ppsr_folder_dir($party, $folder) . '/*.json') ?: [] as $f) {
    $pm = ppsr_read_json($f);
    if (!is_array($pm) || empty($pm['hasPreview']) || !empty($pm['hidden']) || !ppsr_valid(PPSR_PHOTO_RE, $pm['id'] ?? null)) {
        continue;
    }
    $q = 'p=' . $party . '&f=' . rawurlencode($folder) . '&id=' . rawurlencode($pm['id']);
    $photos[] = [
        'id' => $pm['id'],
        'name' => (string)($pm['name'] ?? ''),
        'dateAdded' => (int)($pm['takenAt'] ?? 0),
        'thumbUrl' => '../relay/photo.php?' . $q . '&v=preview',
        'fullUrl' => '../relay/photo.php?' . $q . '&v=full',
        'downloadUrl' => '../relay/photo.php?' . $q . '&v=full&dl=1',
        'hasFull' => !empty($pm['hasFull']),
        'mime' => (string)($pm['fullMime'] ?? 'image/jpeg'),
    ];
}
usort($photos, function ($a, $b) {
    return $b['dateAdded'] <=> $a['dateAdded'] ?: strcmp($b['id'], $a['id']);
});
ppsr_maybe_auto_cleanup();
ppsr_json(200, [
    'ok' => true,
    'folderId' => $folder,
    'folderName' => (string)($meta['folderName'] ?? 'Party Photos'),
    'count' => count($photos),
    'updatedAt' => (string)($meta['updatedAt'] ?? ''),
    'ended' => !empty($meta['ended']),
    'photos' => $photos,
]);
