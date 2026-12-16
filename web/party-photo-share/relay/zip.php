<?php
// Party Photo Share HTTPS relay v001 - desktop ZIP of selected photos (stored, streamed, no ZipArchive needed).
// GET zip.php?p=<party>&ids=a,b,c
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';
ppsr_common_headers();

if (($_SERVER['REQUEST_METHOD'] ?? 'GET') !== 'GET') {
    header('Allow: GET');
    ppsr_json(405, ['ok' => false, 'error' => 'method_not_allowed']);
}
if (!ppsr_rate_ok('zip', 30, 600)) {
    ppsr_json(429, ['ok' => false, 'error' => 'rate_limited']);
}
$party = $_GET['p'] ?? '';
$ids = explode(',', (string)($_GET['ids'] ?? ''));
if (!ppsr_valid(PPSR_PARTY_RE, $party) || count($ids) < 1 || count($ids) > ppsr_settings()['max_zip_photos']) {
    ppsr_json(400, ['ok' => false, 'error' => 'bad_request']);
}
$meta = ppsr_load_meta($party);
if ($meta === null || !ppsr_valid(PPSR_FOLDER_RE, $meta['folderKey'] ?? null)) {
    ppsr_json(404, ['ok' => false, 'error' => 'not_found']);
}
$dir = ppsr_folder_dir($party, $meta['folderKey']);
$entries = [];
$used = [];
foreach ($ids as $id) {
    if (!ppsr_valid(PPSR_PHOTO_RE, $id)) {
        ppsr_json(400, ['ok' => false, 'error' => 'bad_id']);
    }
    $pm = ppsr_read_json($dir . '/' . $id . '.json');
    if ($pm === null || !empty($pm['hidden'])) {
        continue;
    }
    $ext = (!empty($pm['hasFull']) && isset($pm['fullExt']) && in_array($pm['fullExt'], PPSR_FULL_TYPES, true)) ? $pm['fullExt'] : null;
    $path = $ext ? $dir . '/' . $id . '.f.' . $ext : $dir . '/' . $id . '.p.jpg';
    if (!is_file($path)) {
        continue;
    }
    $name = ppsr_safe_filename((string)($pm['name'] ?? ''), $ext ?: 'jpg');
    $base = $name;
    $i = 2;
    while (isset($used[strtolower($name)])) {
        $name = preg_replace('/(\.[a-z0-9]+)$/i', ' (' . $i++ . ')$1', $base);
    }
    $used[strtolower($name)] = true;
    $entries[] = ['path' => $path, 'name' => $name];
}
if (!$entries) {
    ppsr_json(404, ['ok' => false, 'error' => 'nothing_to_zip']);
}
$zipName = ppsr_safe_filename((string)($meta['folderName'] ?? 'party-photos'), 'zip');
header('Content-Type: application/zip');
header('Content-Disposition: attachment; filename="' . $zipName . '"');
header('Cache-Control: no-store');
$offset = 0;
$central = '';
$dosTime = 0;
$dosDate = (1 << 5) | 1 | ((2026 - 1980) << 9);
foreach ($entries as $e) {
    $size = filesize($e['path']);
    $crc = hexdec(hash_file('crc32b', $e['path']));
    $n = $e['name'];
    $local = pack('VvvvvvVVVvv', 0x04034b50, 20, 0x0800, 0, $dosTime, $dosDate, $crc, $size, $size, strlen($n), 0) . $n;
    echo $local;
    readfile($e['path']);
    $central .= pack('VvvvvvvVVVvvvvvVV', 0x02014b50, 20, 20, 0x0800, 0, $dosTime, $dosDate, $crc, $size, $size, strlen($n), 0, 0, 0, 0, 0, $offset) . $n;
    $offset += strlen($local) + $size;
}
echo $central;
echo pack('VvvvvVVv', 0x06054b50, 0, 0, count($entries), count($entries), strlen($central), $offset, 0);
