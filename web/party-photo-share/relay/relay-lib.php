<?php
// Party Photo Share HTTPS relay v001 - shared helpers (blocked from the web by .htaccess).
// Storage: <relay>/data/parties/<partyId>/meta.json and f-<folderKey>/<photoId>.{json,p.jpg,f.<ext>}
declare(strict_types=1);

const PPSR_VERSION = 'relay-v001';
const PPSR_PARTY_RE = '~^[a-f0-9]{32}$~D';
const PPSR_FOLDER_RE = '~^[A-Za-z0-9_-]{1,64}$~D';
const PPSR_PHOTO_RE = '~^[A-Za-z0-9_-]{1,40}$~D';
const PPSR_FULL_TYPES = ['image/jpeg' => 'jpg', 'image/png' => 'png', 'image/webp' => 'webp'];

function ppsr_settings(): array
{
    static $s = null;
    if ($s !== null) {
        return $s;
    }
    $s = [
        'retention_days' => 7,
        'max_preview_bytes' => 1536 * 1024,
        'max_full_bytes' => 25 * 1024 * 1024,
        'max_photos_per_party' => 3000,
        'max_zip_photos' => 200,
        'auto_cleanup_every_seconds' => 6 * 3600,
        'storage_dir' => __DIR__ . '/data',
    ];
    $file = __DIR__ . '/relay-config.php';
    if (is_file($file)) {
        $o = include $file;
        if (is_array($o)) {
            foreach ($o as $k => $v) {
                if (array_key_exists($k, $s) && gettype($v) === gettype($s[$k])) {
                    $s[$k] = $v;
                }
            }
        }
    }
    $s['retention_days'] = max(1, min(90, (int)$s['retention_days']));
    return $s;
}

/** Reuses the existing redirect token: ../config.php (same file and rules as update.php / lib.php). */
function ppsr_sync_token(): ?string
{
    $file = dirname(__DIR__) . '/config.php';
    if (!is_file($file)) {
        return null;
    }
    $cfg = include $file;
    if (!is_array($cfg) || !isset($cfg['sync_token']) || !is_string($cfg['sync_token'])) {
        return null;
    }
    $t = $cfg['sync_token'];
    if (strlen($t) < 24 || strpos($t, 'CHANGE_ME') !== false) {
        return null;
    }
    return $t;
}

function ppsr_json(int $code, array $body): void
{
    http_response_code($code);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
    echo json_encode($body, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    exit;
}

function ppsr_common_headers(): void
{
    header('X-Robots-Tag: noindex, nofollow');
    header('X-Content-Type-Options: nosniff');
    header('Referrer-Policy: no-referrer');
}

function ppsr_client_ip(): string
{
    $ip = $_SERVER['REMOTE_ADDR'] ?? '0.0.0.0';
    return is_string($ip) ? $ip : '0.0.0.0';
}

function ppsr_storage(): string
{
    $dir = ppsr_settings()['storage_dir'];
    if (!is_dir($dir)) {
        @mkdir($dir, 0750, true);
    }
    $ht = $dir . '/.htaccess';
    if (is_dir($dir) && !is_file($ht)) {
        @file_put_contents($ht, "Options -Indexes\n<IfModule mod_authz_core.c>\nRequire all denied\n</IfModule>\n<IfModule !mod_authz_core.c>\nOrder allow,deny\nDeny from all\n</IfModule>\n");
    }
    if (is_dir($dir) && !is_file($dir . '/index.html')) {
        @file_put_contents($dir . '/index.html', '');
    }
    return $dir;
}

function ppsr_parties_dir(): string
{
    $d = ppsr_storage() . '/parties';
    if (!is_dir($d)) {
        @mkdir($d, 0750, true);
    }
    return $d;
}

function ppsr_valid(string $re, $v): bool
{
    return is_string($v) && preg_match($re, $v) === 1;
}

function ppsr_party_dir(string $party): string
{
    return ppsr_parties_dir() . '/' . $party;
}

function ppsr_folder_dir(string $party, string $folder): string
{
    return ppsr_party_dir($party) . '/f-' . $folder;
}

function ppsr_write_atomic(string $path, string $bytes): bool
{
    $tmp = $path . '.' . bin2hex(random_bytes(6)) . '.tmp';
    if (file_put_contents($tmp, $bytes, LOCK_EX) === false) {
        return false;
    }
    @chmod($tmp, 0640);
    if (!@rename($tmp, $path)) {
        @unlink($tmp);
        return false;
    }
    return true;
}

function ppsr_read_json(string $path): ?array
{
    $raw = @file_get_contents($path);
    if ($raw === false) {
        return null;
    }
    $d = json_decode($raw, true);
    return is_array($d) ? $d : null;
}

function ppsr_write_json(string $path, array $data): bool
{
    $j = json_encode($data, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    return $j !== false && ppsr_write_atomic($path, $j . "\n");
}

function ppsr_clean_text($s, int $max): string
{
    if (!is_string($s)) {
        return '';
    }
    $s = preg_replace('/[\x00-\x1F\x7F]+/u', ' ', $s);
    if ($s === null) {
        return '';
    }
    $s = trim($s);
    return function_exists('mb_substr') ? mb_substr($s, 0, $max, 'UTF-8') : substr($s, 0, $max);
}

/** Simple fixed-window limiter stored under data/_rl. Returns false when over the limit. */
function ppsr_rate_ok(string $bucket, int $limit, int $windowSec): bool
{
    $dir = ppsr_storage() . '/_rl';
    if (!is_dir($dir)) {
        @mkdir($dir, 0750, true);
    }
    $win = intdiv(time(), $windowSec);
    $file = $dir . '/' . sha1($bucket . '|' . ppsr_client_ip()) . '.json';
    $fh = @fopen($file, 'c+');
    if ($fh === false) {
        return true; // never lock guests out because of a storage hiccup
    }
    flock($fh, LOCK_EX);
    $raw = stream_get_contents($fh);
    $d = json_decode($raw === false ? '' : $raw, true);
    if (!is_array($d) || ($d['w'] ?? -1) !== $win) {
        $d = ['w' => $win, 'n' => 0];
    }
    $d['n']++;
    ftruncate($fh, 0);
    rewind($fh);
    fwrite($fh, json_encode($d));
    flock($fh, LOCK_UN);
    fclose($fh);
    return $d['n'] <= $limit;
}

/** Token check shared by upload/state/cleanup. Exits with 401/429/503 on failure. */
function ppsr_require_token(): void
{
    $token = ppsr_sync_token();
    if ($token === null) {
        ppsr_json(503, ['ok' => false, 'error' => 'not_configured']);
    }
    if (!is_dir(ppsr_storage() . '/_rl')) {
        @mkdir(ppsr_storage() . '/_rl', 0750, true);
    }
    $failFile = ppsr_storage() . '/_rl/fail-' . sha1(ppsr_client_ip()) . '.json';
    $now = time();
    $fails = array_values(array_filter((array)(ppsr_read_json($failFile)['t'] ?? []), function ($t) use ($now) {
        return is_int($t) && $t > $now - 600;
    }));
    if (count($fails) >= 10) {
        ppsr_json(429, ['ok' => false, 'error' => 'too_many_attempts']);
    }
    $supplied = $_SERVER['HTTP_X_SYNC_TOKEN'] ?? '';
    if (!is_string($supplied) || $supplied === '' || !hash_equals($token, $supplied)) {
        $fails[] = $now;
        @ppsr_write_json($failFile, ['t' => $fails]);
        usleep(400000);
        ppsr_json(401, ['ok' => false, 'error' => 'unauthorized']);
    }
}

function ppsr_load_meta(string $party): ?array
{
    return ppsr_read_json(ppsr_party_dir($party) . '/meta.json');
}

/** Creates the party if needed and makes $folder the current folder. */
function ppsr_open_party(string $party, string $folder, string $folderName): array
{
    $pdir = ppsr_party_dir($party);
    if (!is_dir($pdir) && !@mkdir($pdir, 0750, true) && !is_dir($pdir)) {
        ppsr_json(500, ['ok' => false, 'error' => 'storage_failed']);
    }
    $meta = ppsr_load_meta($party) ?? ['partyId' => $party, 'createdAt' => gmdate('c')];
    $changed = ($meta['folderKey'] ?? null) !== $folder || ($folderName !== '' && ($meta['folderName'] ?? '') !== $folderName) || !empty($meta['ended']);
    $meta['folderKey'] = $folder;
    if ($folderName !== '') {
        $meta['folderName'] = $folderName;
    } elseif (!isset($meta['folderName'])) {
        $meta['folderName'] = 'Party Photos';
    }
    $meta['ended'] = false;
    $meta['updatedAt'] = gmdate('c');
    $fdir = ppsr_folder_dir($party, $folder);
    if (!is_dir($fdir)) {
        @mkdir($fdir, 0750, true);
    }
    if ($changed || !is_file($pdir . '/meta.json') || (time() - (int)@filemtime($pdir . '/meta.json')) > 300) {
        ppsr_write_json($pdir . '/meta.json', $meta);
    }
    return $meta;
}

/** Recursive delete limited to a directory strictly inside data/parties. Never follows symlinks. */
function ppsr_rmtree(string $dir): bool
{
    $root = realpath(ppsr_parties_dir());
    $real = realpath($dir);
    if ($root === false || $real === false || strpos($real, $root . DIRECTORY_SEPARATOR) !== 0 || is_link($dir)) {
        return false;
    }
    $ok = true;
    $items = scandir($real);
    if ($items === false) {
        return false;
    }
    foreach ($items as $it) {
        if ($it === '.' || $it === '..') {
            continue;
        }
        $p = $real . DIRECTORY_SEPARATOR . $it;
        if (is_link($p) || is_file($p)) {
            $ok = @unlink($p) && $ok;
        } elseif (is_dir($p)) {
            $ok = ppsr_rmtree($p) && $ok;
        }
    }
    return @rmdir($real) && $ok;
}

/**
 * Deletes relay party folders whose last activity is older than $days (or exactly $onlyParty).
 * Only names matching PPSR_PARTY_RE inside data/parties are ever touched.
 */
function ppsr_cleanup(?int $days = null, ?string $onlyParty = null): array
{
    $days = $days ?? ppsr_settings()['retention_days'];
    $cut = time() - $days * 86400;
    $root = ppsr_parties_dir();
    $deleted = [];
    $kept = 0;
    foreach (scandir($root) ?: [] as $name) {
        if (!ppsr_valid(PPSR_PARTY_RE, $name)) {
            continue;
        }
        $dir = $root . '/' . $name;
        if (!is_dir($dir) || is_link($dir)) {
            continue;
        }
        if ($onlyParty !== null) {
            if ($name !== $onlyParty) {
                continue;
            }
        } else {
            $meta = ppsr_read_json($dir . '/meta.json');
            $last = max((int)@filemtime($dir . '/meta.json'), (int)@filemtime($dir), isset($meta['updatedAt']) ? (int)strtotime((string)$meta['updatedAt']) : 0);
            if ($last >= $cut) {
                $kept++;
                continue;
            }
        }
        if (ppsr_rmtree($dir)) {
            $deleted[] = $name;
        }
    }
    // old limiter files
    foreach (glob(ppsr_storage() . '/_rl/*.json') ?: [] as $f) {
        if (filemtime($f) < time() - 86400) {
            @unlink($f);
        }
    }
    return ['deleted' => $deleted, 'kept' => $kept, 'retentionDays' => $days];
}

/** Lightweight scheduler: runs ppsr_cleanup() at most once per auto_cleanup_every_seconds. */
function ppsr_maybe_auto_cleanup(): void
{
    $stamp = ppsr_storage() . '/.last-cleanup';
    $every = (int)ppsr_settings()['auto_cleanup_every_seconds'];
    if (is_file($stamp) && (time() - (int)filemtime($stamp)) < $every) {
        return;
    }
    $fh = @fopen($stamp, 'c');
    if ($fh === false || !flock($fh, LOCK_EX | LOCK_NB)) {
        return;
    }
    @touch($stamp);
    try {
        ppsr_cleanup();
    } finally {
        flock($fh, LOCK_UN);
        fclose($fh);
    }
}

function ppsr_sniff(string $bytes): ?string
{
    if (strncmp($bytes, "\xFF\xD8\xFF", 3) === 0) {
        $t = 'image/jpeg';
    } elseif (strncmp($bytes, "\x89PNG\r\n\x1A\n", 8) === 0) {
        $t = 'image/png';
    } elseif (substr($bytes, 0, 4) === 'RIFF' && substr($bytes, 8, 4) === 'WEBP') {
        $t = 'image/webp';
    } else {
        return null;
    }
    if (function_exists('getimagesizefromstring')) {
        $info = @getimagesizefromstring($bytes);
        if ($info === false || ($info['mime'] ?? '') !== $t || $info[0] < 1 || $info[1] < 1 || $info[0] > 20000 || $info[1] > 20000) {
            return null;
        }
    }
    return $t;
}

function ppsr_safe_filename(string $name, string $ext): string
{
    $base = preg_replace('/\.[A-Za-z0-9]{1,5}$/', '', $name);
    $base = preg_replace('/[^A-Za-z0-9._() -]+/', '_', (string)$base);
    $base = trim((string)$base, ' ._');
    if ($base === '') {
        $base = 'party-photo';
    }
    return substr($base, 0, 80) . '.' . $ext;
}
