<?php
// Party Photo Share permanent redirect v002 (forwards to the HTTPS gallery of the current party, or the local LAN URL) - https://computingmadeeasy.org/party-photo-share/
// GET: 302 to the phone's current local http://<ip>:<port>/ ; else a friendly info page.
declare(strict_types=1);
require __DIR__ . '/lib-v002.php';

header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
header('Pragma: no-cache');
header('Expires: 0');
header('X-Robots-Tag: noindex, nofollow');
header('Referrer-Policy: no-referrer');

$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
if ($method !== 'GET' && $method !== 'HEAD') {
    header('Allow: GET, HEAD');
    http_response_code(405);
    exit;
}

$cfg = pps_load_config();
$maxAge = $cfg !== null ? $cfg['max_age_seconds'] : 86400;
$forceInfo = isset($_GET['info']) && $_GET['info'] === '1';
$record = $forceInfo ? null : pps_read_target_v002($maxAge);

if ($record !== null) {
    header('Location: ' . $record['target'], true, 302);
    exit;
}

http_response_code(200);
header('Content-Type: text/html; charset=utf-8');
?><!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex, nofollow">
<title>Party Photo Share</title>
<style>
  :root { color-scheme: light dark; }
  body { margin: 0; font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; background: #f6f7fb; color: #1b1c20; }
  main { max-width: 440px; margin: 0 auto; padding: 32px 20px 48px; }
  h1 { font-size: 1.5rem; margin: 0 0 4px; }
  p.lead { margin: 0 0 20px; color: #55585f; }
  .card { background: #fff; border-radius: 20px; padding: 18px 20px; margin: 0 0 14px; box-shadow: 0 1px 3px rgba(0,0,0,.08); }
  ol { margin: 8px 0 0; padding-left: 20px; line-height: 1.6; }
  a.btn { display: block; text-align: center; background: #1a73e8; color: #fff; text-decoration: none; padding: 16px; border-radius: 999px; font-weight: 600; margin-top: 18px; }
  small { color: #6b6e75; display: block; margin-top: 14px; text-align: center; }
  @media (prefers-color-scheme: dark) {
    body { background: #121316; color: #e8e9ee; }
    .card { background: #1e2024; box-shadow: none; }
    p.lead, small { color: #a9acb4; }
  }
</style>
</head>
<body>
<main>
  <h1>Party Photo Share</h1>
  <p class="lead">The photo gallery isn't live right now.</p>
  <div class="card">
    <strong>To see the photos</strong>
    <ol>
      <li>Join Freddy's Wi-Fi or his phone's hotspot.</li>
      <li>Make sure he has tapped <em>Start Sharing</em>.</li>
      <li>Tap <em>Try again</em> below.</li>
    </ol>
    <a class="btn" href="./">Try again</a>
  </div>
  <small>You must be on the same network as the phone for the gallery to open.</small>
</main>
</body>
</html>
