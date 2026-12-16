<?php
// Party Photo Share redirect v001 - shared helpers (not web-accessible, see .htaccess).
declare(strict_types=1);

const PPS_PORT_MIN = 1024;
const PPS_PORT_MAX = 65535;
const PPS_TARGET_FILE = __DIR__ . '/current-target.json';

/**
 * Strictly parses "http://<private LAN IPv4>:<port>/" and returns ['ip'=>..., 'port'=>...]
 * or null. Anything else (hostnames, public IPs, paths, queries, https, userinfo) is rejected
 * so this endpoint can never be abused as an open redirect.
 */
function pps_parse_lan_target($target)
{
    if (!is_string($target) || strlen($target) > 40) {
        return null;
    }
    if (!preg_match('~^http://(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})/$~D', $target, $m)) {
        return null;
    }
    $octets = [];
    for ($i = 1; $i <= 4; $i++) {
        if (strlen($m[$i]) > 1 && $m[$i][0] === '0') {
            return null; // no leading zeros (ambiguous octal forms)
        }
        $v = (int)$m[$i];
        if ($v > 255) {
            return null;
        }
        $octets[] = $v;
    }
    if (strlen($m[5]) > 1 && $m[5][0] === '0') {
        return null;
    }
    $port = (int)$m[5];
    if ($port < PPS_PORT_MIN || $port > PPS_PORT_MAX) {
        return null;
    }
    $a = $octets[0];
    $b = $octets[1];
    $private = ($a === 10)
        || ($a === 172 && $b >= 16 && $b <= 31)
        || ($a === 192 && $b === 168);
    if (!$private) {
        return null;
    }
    return ['ip' => implode('.', $octets), 'port' => $port];
}

function pps_clean_folder_name($name)
{
    if (!is_string($name)) {
        return '';
    }
    $name = preg_replace('/[\x00-\x1F\x7F]+/u', ' ', $name);
    if ($name === null) {
        return '';
    }
    $name = trim($name);
    if (function_exists('mb_substr')) {
        return mb_substr($name, 0, 80, 'UTF-8');
    }
    return substr($name, 0, 80);
}

/** Atomic write: temp file in the same directory, then rename(). */
function pps_write_json_atomic($path, array $data)
{
    $json = json_encode($data, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    if ($json === false) {
        return false;
    }
    $tmp = $path . '.' . bin2hex(random_bytes(6)) . '.tmp';
    if (file_put_contents($tmp, $json . "\n", LOCK_EX) === false) {
        return false;
    }
    @chmod($tmp, 0640);
    if (!@rename($tmp, $path)) {
        @unlink($tmp);
        return false;
    }
    return true;
}

/** Returns the stored, re-validated target record or null (missing, corrupt, invalid or stale). */
function pps_read_target($maxAgeSeconds = 86400)
{
    $raw = @file_get_contents(PPS_TARGET_FILE);
    if ($raw === false) {
        return null;
    }
    $data = json_decode($raw, true);
    if (!is_array($data) || pps_parse_lan_target($data['target'] ?? null) === null) {
        return null;
    }
    $updated = isset($data['updatedAt']) && is_string($data['updatedAt']) ? strtotime($data['updatedAt']) : false;
    if ($maxAgeSeconds > 0 && ($updated === false || (time() - $updated) > $maxAgeSeconds)) {
        return null;
    }
    return $data;
}

/** Loads config.php; returns null when missing or when the token is unset / too short. */
function pps_load_config()
{
    $file = __DIR__ . '/config.php';
    if (!is_file($file)) {
        return null;
    }
    $cfg = include $file;
    if (!is_array($cfg) || !isset($cfg['sync_token']) || !is_string($cfg['sync_token'])) {
        return null;
    }
    if (strlen($cfg['sync_token']) < 24 || strpos($cfg['sync_token'], 'CHANGE_ME') !== false) {
        return null;
    }
    $cfg['max_age_seconds'] = isset($cfg['max_age_seconds']) ? (int)$cfg['max_age_seconds'] : 86400;
    return $cfg;
}
