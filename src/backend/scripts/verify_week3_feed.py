#!/usr/bin/env python3
"""Run the main backend suite against an isolated MySQL instance."""
import base64
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time


def main():
    backend = Path(__file__).resolve().parents[1]
    mysql_dir = Path(os.environ.get("MYSQL_BIN", "/opt/homebrew/opt/mysql@8.4/bin"))
    server = str(mysql_dir / "mysqld")
    client = str(mysql_dir / "mysql")
    with tempfile.TemporaryDirectory(prefix="m02w3-", dir="/tmp") as temporary:
        work = Path(temporary)
        socket_path = work / "mysql.sock"
        log = work / "mysql.log"
        settings = [server, "--no-defaults", f"--datadir={work / 'data'}", f"--log-error={log}"]
        subprocess.run([*settings, "--initialize-insecure"], check=True)
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        with subprocess.Popen([*settings, f"--socket={socket_path}", f"--port={port}",
                               "--bind-address=127.0.0.1", "--mysqlx=0", "--skip-log-bin"]) as process:
            try:
                cli = [client, "--no-defaults", f"--socket={socket_path}", "-uroot"]
                for _ in range(100):
                    if subprocess.run([*cli, "-e", "SELECT 1"], capture_output=True).returncode == 0:
                        break
                    if process.poll() is not None:
                        raise RuntimeError(log.read_text())
                    time.sleep(0.2)
                else:
                    raise RuntimeError("Temporary MySQL did not start")
                password = secrets.token_hex(24)
                subprocess.run(cli, input=(
                    "CREATE DATABASE week3 CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;"
                    f"CREATE USER 'week3'@'127.0.0.1' IDENTIFIED BY '{password}';"
                    "GRANT ALL ON week3.* TO 'week3'@'127.0.0.1';"
                    f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{secrets.token_hex(24)}';"
                ), text=True, check=True, capture_output=True)
                env = dict(os.environ,
                           MOMENTS_DB_URL=(f"jdbc:mysql://127.0.0.1:{port}/week3?"
                                           "connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
                                           "&allowPublicKeyRetrieval=true&sslMode=DISABLED"),
                           MOMENTS_DB_USER="week3", MOMENTS_DB_PASSWORD=password,
                           MOMENTS_JWT_SECRET=base64.b64encode(secrets.token_bytes(48)).decode(),
                           MOMENTS_MEDIA_DIR=str(work / "media"),
                           MOMENTS_LLM_ENABLED="false")
                return subprocess.run(["mvn", "-B", "-ntp", "verify", *sys.argv[1:]],
                                      cwd=backend, env=env).returncode
            finally:
                process.terminate()
                try:
                    process.wait(timeout=25)
                except subprocess.TimeoutExpired:
                    process.kill()


if __name__ == "__main__":
    raise SystemExit(main())
