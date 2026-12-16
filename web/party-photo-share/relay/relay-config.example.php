<?php
// Optional, NOT secret. Copy to relay-config.php on the server to override defaults.
// The upload token is NOT here: the relay reuses ../config.php (the redirect's sync_token).
return [
    'retention_days' => 7,              // cleanup deletes party folders idle longer than this
    'max_full_bytes' => 25 * 1024 * 1024,
    'max_preview_bytes' => 1536 * 1024,
    'max_photos_per_party' => 3000,
    'auto_cleanup_every_seconds' => 21600,
];
