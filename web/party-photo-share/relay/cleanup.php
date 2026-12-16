<?php
// Party Photo Share HTTPS relay v001 - retention cleanup.
// Deletes ONLY relay party folders (data/parties/<32 hex>) older than retention_days (default 7).
//   CLI / cron:  php cleanup.php [--days=7] [--party=<32 hex>]
//   HTTP:        POST cleanup.php  X-Sync-Token  JSON {"days":7} or {"party":"<32 hex>"}
// Also runs automatically (at most every 6 h) from list.php / upload.php / state.php requests.
declare(strict_types=1);
require __DIR__ . '/relay-lib.php';

if (PHP_SAPI === 'cli') {
    $opts = getopt('', ['days::', 'party::']);
    $days = isset($opts['days']) ? max(1, (int)$opts['days']) : null;
    $party = isset($opts['party']) && ppsr_valid(PPSR_PARTY_RE, $opts['party']) ? $opts['party'] : null;
    if (isset($opts['party']) && $party === null) {
        fwrite(STDERR, "invalid --party\n");
        exit(2);
    }
    $r = ppsr_cleanup($days, $party);
    @touch(ppsr_storage() . '/.last-cleanup');
    echo json_encode(['ok' => true] + $r, JSON_UNESCAPED_SLASHES) . "\n";
    exit(0);
}
ppsr_common_headers();
if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') {
    header('Allow: POST');
    ppsr_json(405, ['ok' => false, 'error' => 'method_not_allowed']);
}
ppsr_require_token();
$raw = file_get_contents('php://input', false, null, 0, 1025);
$d = json_decode($raw === false ? '' : $raw, true);
$d = is_array($d) ? $d : [];
$party = null;
if (isset($d['party'])) {
    if (!ppsr_valid(PPSR_PARTY_RE, $d['party'])) {
        ppsr_json(400, ['ok' => false, 'error' => 'bad_party']);
    }
    $party = $d['party'];
}
$days = isset($d['days']) ? max(1, min(90, (int)$d['days'])) : null;
$r = ppsr_cleanup($days, $party);
@touch(ppsr_storage() . '/.last-cleanup');
ppsr_json(200, ['ok' => true] + $r);
