<?php
/**
 * A FAKE mail server, only for the automatic tests (otp_test.php starts it as a separate PHP process).
 * It never sends anything anywhere: it records what it receives in a folder.
 *
 *   php fake_smtp.php <port> <folder> <plain|ssl|starttls> [certificate.pem]
 *
 * The test chooses how it behaves by writing the word in <folder>/mode:
 *   ok | auth_fail | rcpt_reject | data_reject | bad_greeting | hang
 * Received mails: <folder>/inbox/1.eml, 2.eml ...   Commands seen: <folder>/commands.log
 */
[$self, $port, $dir, $security] = $argv + [null, null, null, 'plain'];
$cert = $argv[4] ?? null;
@mkdir("$dir/inbox", 0777, true);

$context = stream_context_create();
$flags = STREAM_SERVER_BIND | STREAM_SERVER_LISTEN;
if ($security === 'ssl') {
    stream_context_set_option($context, 'ssl', 'local_cert', $cert);
    stream_context_set_option($context, 'ssl', 'verify_peer', false);
    $server = stream_socket_server("ssl://127.0.0.1:$port", $errno, $errstr, $flags, $context);
} else {
    $server = stream_socket_server("tcp://127.0.0.1:$port", $errno, $errstr, $flags, $context);
}
if (!$server) { fwrite(STDERR, "fake smtp: $errstr\n"); exit(1); }

function logcmd(string $dir, string $line): void { file_put_contents("$dir/commands.log", $line . "\n", FILE_APPEND); }

while (true) {
    $conn = @stream_socket_accept($server, 30);
    if (!$conn) continue;
    stream_set_timeout($conn, 15);
    $mode = trim((string)@file_get_contents("$dir/mode")) ?: 'ok';
    $say = function (string $text) use ($conn) { fwrite($conn, $text . "\r\n"); };

    if ($mode === 'hang') { sleep(8); fclose($conn); continue; }
    if ($mode === 'bad_greeting') { $say('554 no service'); fclose($conn); continue; }
    $say('220 fake.smtp ready');

    $stage = 'cmd'; $rcpt = ''; $from = ''; $data = '';
    while (($line = fgets($conn, 4096)) !== false) {
        $line = rtrim($line, "\r\n");
        if ($stage === 'data') {
            if ($line === '.') {
                $n = count(glob("$dir/inbox/*.eml")) + 1;
                file_put_contents("$dir/inbox/$n.eml", "X-Envelope-From: $from\nX-Envelope-To: $rcpt\n\n" . $data);
                $say('250 queued');
                $stage = 'cmd'; $data = '';
            } else {
                $data .= (strlen($line) && $line[0] === '.' ? substr($line, 1) : $line) . "\r\n";    // undo dot-stuffing
            }
            continue;
        }
        logcmd($dir, preg_match('/^[A-Za-z0-9+\/=]{4,}$/', $line) && $stage !== 'cmd' ? "[auth-data] $line" : $line);
        $upper = strtoupper($line);
        if (strpos($upper, 'EHLO') === 0)      { $say('250-fake.smtp'); $say('250-AUTH LOGIN'); $say('250 8BITMIME'); }
        elseif ($upper === 'STARTTLS' && $security === 'starttls') {
            $say('220 go ahead');
            stream_context_set_option($conn, 'ssl', 'local_cert', $cert);
            if (!@stream_socket_enable_crypto($conn, true, STREAM_CRYPTO_METHOD_TLS_SERVER)) break;
        }
        elseif ($upper === 'AUTH LOGIN')       { $say('334 VXNlcm5hbWU6'); $stage = 'user'; }
        elseif ($stage === 'user')             { file_put_contents("$dir/auth_user", base64_decode($line)); $say('334 UGFzc3dvcmQ6'); $stage = 'pass'; }
        elseif ($stage === 'pass')             {
            file_put_contents("$dir/auth_pass", base64_decode($line));
            if ($mode === 'auth_fail') $say('535 5.7.8 Username and Password not accepted'); else $say('235 authenticated');
            $stage = 'cmd';
        }
        elseif (strpos($upper, 'MAIL FROM:') === 0) { $from = trim(substr($line, 10), ' <>'); $say('250 ok'); }
        elseif (strpos($upper, 'RCPT TO:') === 0)   {
            if ($mode === 'rcpt_reject') { $say('550 mailbox unavailable'); } else { $rcpt = trim(substr($line, 8), ' <>'); $say('250 ok'); }
        }
        elseif ($upper === 'DATA')             { if ($mode === 'data_reject') $say('554 transaction failed'); else { $say('354 end with .'); $stage = 'data'; } }
        elseif ($upper === 'QUIT')             { $say('221 bye'); break; }
        else                                   { $say('250 ok'); }
    }
    @fclose($conn);
}
