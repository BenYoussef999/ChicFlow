<?php
declare(strict_types=1);
/**
 * Shared by ai_test.php, otp_test.php and ratelimit_test.php: starts helper PHP servers (a fake Gemini, a fake
 * mail server, a second copy of the API) and stops them at the end.
 * If a server cannot start, it says WHY (the server's own output is saved in a log file and shown).
 */

// "Nowhere" for output we do not want to see (a different name on Windows)
if (!defined('NULL_DEVICE')) define('NULL_DEVICE', PHP_OS_FAMILY === 'Windows' ? 'NUL' : '/dev/null');

$GLOBALS['TEST_PROCS'] = [];
register_shutdown_function(function () {
    foreach ($GLOBALS['TEST_PROCS'] as $p) {
        if (is_resource($p)) @proc_terminate($p);
    }
});

function free_port(): int
{
    $s = stream_socket_server('tcp://127.0.0.1:0');
    $name = stream_socket_get_name($s, false);
    fclose($s);
    return (int)substr($name, strrpos($name, ':') + 1);
}

/**
 * Starts $cmd and waits (up to 15 s) until it accepts connections on 127.0.0.1:$port.
 * $env = variables the new process must see (set in this process: the child inherits them).
 */
function start_process(array $cmd, string $cwd, array $env, int $port, string $label = 'server'): void
{
    $log = sys_get_temp_dir() . DIRECTORY_SEPARATOR . "chicflow_test_{$label}_{$port}.log";
    @unlink($log);
    foreach ($env as $name => $value) putenv("$name=$value");

    $why = '';
    $p = @proc_open($cmd, [0 => ['file', NULL_DEVICE, 'r'], 1 => ['file', $log, 'w'], 2 => ['redirect', 1]], $pipes, $cwd);
    if (!is_resource($p)) {
        $why = 'PHP could not start the process: ' . (error_get_last()['message'] ?? 'unknown error');
    } else {
        $GLOBALS['TEST_PROCS'][] = $p;
        for ($i = 0; $i < 150; $i++) {
            $f = @fsockopen('127.0.0.1', $port, $en, $es, 0.2);
            if ($f) {
                fclose($f);
                usleep(400000);                         // somebody answered: is it OUR server, or another program on that port?
                if (proc_get_status($p)['running']) return;
                $why = 'another program already uses port ' . $port . ' (our server stopped at once)';
                break;
            }
            $status = proc_get_status($p);
            if (!$status['running']) { $why = 'the server stopped right after starting (exit code ' . $status['exitcode'] . ')'; break; }
            usleep(100000);
        }
        if ($why === '') $why = 'the server did not answer within 15 seconds';
    }

    echo "\nCould not start the test server \"$label\" on port $port: $why.\n";
    echo "Command: " . implode(' ', array_map(fn($a) => strpos($a, ' ') !== false ? "\"$a\"" : $a, $cmd)) . "\n";
    echo "Folder:  $cwd\n";
    $output = is_file($log) ? trim((string)file_get_contents($log)) : '';
    if ($output !== '') {
        $lines = explode("\n", $output);
        echo "What the server printed (last lines):\n  " . implode("\n  ", array_slice($lines, -12)) . "\n";
    }
    echo "Things to check: is another program using that port? Does 'php -v' work in this terminal? "
       . "Try the command above in a second terminal to see its error.\n";
    exit(1);
}
