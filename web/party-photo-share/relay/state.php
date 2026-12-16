<?php
// Party Photo Share HTTPS relay v001 - party state (party phone -> IONOS).
// POST JSON {"party":"<32 hex>","folderKey":"...","folderName":"...","action":"open"|"end"|"remove","photoId":"..."}
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';
ppsr_common_headers();

if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') {
    header('Allow: POST');
    ppsr_json(405, ['ok' => false, 'error' => 'method_not_allowed']);
}
ppsr_require_token();
$raw = file_get_contents('php://input', false, null, 0, 4097);
if ($raw === false || strlen($raw) > 4096) {
    ppsr_json(413, ['ok' => false, 'error' => 'payload_too_large']);
}
$d = json_decode($raw, true);
if (!is_array($d) || !ppsr_valid(PPSR_PARTY_RE, $d['party'] ?? null)) {
    ppsr_json(400, ['ok' => false, 'error' => 'bad_request']);
}
$party = $d['party'];
$action = $d['action'] ?? 'open';
if ($action === 'open') {
    if (!ppsr_valid(PPSR_FOLDER_RE, $d['folderKey'] ?? null)) {
        ppsr_json(400, ['ok' => false, 'error' => 'bad_folder']);
    }
    $meta = ppsr_open_party($party, $d['folderKey'], ppsr_clean_text($d['folderName'] ?? '', 80));
    $have = [];
    foreach (glob(ppsr_folder_dir($party, $d['folderKey']) . '/*.json') ?: [] as $f) {
        $pm = ppsr_read_json($f);
        if (is_array($pm) && isset($pm['id'])) {
            $have[] = ['id' => (string)$pm['id'], 'preview' => !empty($pm['hasPreview']), 'full' => !empty($pm['hasFull'])];
        }
    }
    ppsr_maybe_auto_cleanup();
    ppsr_json(200, ['ok' => true, 'party' => $party, 'folderKey' => $meta['folderKey'], 'have' => $have, 'retentionDays' => ppsr_settings()['retention_days']]);
}
$meta = ppsr_load_meta($party);
if ($meta === null) {
    ppsr_json(404, ['ok' => false, 'error' => 'unknown_party']);
}
if ($action === 'end') {
    $meta['ended'] = true;
    $meta['updatedAt'] = gmdate('c');
    ppsr_write_json(ppsr_party_dir($party) . '/meta.json', $meta);
    ppsr_json(200, ['ok' => true, 'ended' => true]);
}
if ($action === 'remove') {
    // Photo deleted on the phone: hide it from the gallery (files are removed by retention cleanup).
    $id = $d['photoId'] ?? null;
    $folder = $d['folderKey'] ?? null;
    if (!ppsr_valid(PPSR_PHOTO_RE, $id) || !ppsr_valid(PPSR_FOLDER_RE, $folder)) {
        ppsr_json(400, ['ok' => false, 'error' => 'bad_request']);
    }
    $p = ppsr_folder_dir($party, $folder) . '/' . $id . '.json';
    $pm = ppsr_read_json($p);
    if ($pm !== null) {
        $pm['hidden'] = true;
        ppsr_write_json($p, $pm);
    }
    ppsr_json(200, ['ok' => true, 'hidden' => $pm !== null]);
}
ppsr_json(400, ['ok' => false, 'error' => 'bad_action']);
