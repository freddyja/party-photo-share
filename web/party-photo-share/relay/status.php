<?php
// Party Photo Share HTTPS relay v001 - health check (no secrets).
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';
ppsr_common_headers();
$dir = ppsr_storage();
$stamp = $dir . '/.last-cleanup';
ppsr_json(200, [
    'ok' => true,
    'version' => PPSR_VERSION,
    'configured' => ppsr_sync_token() !== null,
    'storageWritable' => is_dir($dir) && is_writable($dir),
    'retentionDays' => ppsr_settings()['retention_days'],
    'lastCleanup' => is_file($stamp) ? gmdate('c', (int)filemtime($stamp)) : null,
    'time' => gmdate('c'),
]);
