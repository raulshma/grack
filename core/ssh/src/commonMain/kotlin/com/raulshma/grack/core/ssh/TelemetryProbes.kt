package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.CustomProbeDefinition
import com.raulshma.grack.core.model.OsCapabilities

object TelemetryProbes {
    fun detectCapabilitiesScript(): String = """
        echo "===UNAME==="
        uname -s -r -m
        echo "===OS==="
        grep -E '^(PRETTY_NAME|ID)=' /etc/os-release 2>/dev/null || true
        echo "===UID==="
        id -u 2>/dev/null || true
        echo "===MODEL==="
        tr -d '\0' < /proc/device-tree/model 2>/dev/null || true
        echo "===BINS==="
        for b in docker podman pct systemctl smartctl zpool nvidia-smi vcgencmd; do
          command -v "${'$'}b" >/dev/null 2>&1 && echo "${'$'}b=1" || echo "${'$'}b=0"
        done
        if docker compose version >/dev/null 2>&1 || command -v docker-compose >/dev/null 2>&1; then
          echo "docker_compose=1"
        else
          echo "docker_compose=0"
        fi
        sudo -n true >/dev/null 2>&1 && echo "sudo=1" || echo "sudo=0"
    """.trimIndent()

    fun buildCompositeProbe(
        capabilities: OsCapabilities,
        customProbes: List<CustomProbeDefinition> = emptyList(),
    ): String = buildString {
        appendLine("echo '===CPU==='")
        appendLine("grep '^cpu' /proc/stat 2>/dev/null || true")
        appendLine("echo '===MEM==='")
        appendLine("grep -E '^(MemTotal|MemAvailable|MemFree|Buffers|Cached|SwapTotal|SwapFree):' /proc/meminfo 2>/dev/null || true")
        appendLine("echo '===LOAD==='")
        appendLine("cat /proc/loadavg 2>/dev/null || true")
        appendLine("echo '===UPTIME==='")
        appendLine("cut -d' ' -f1 /proc/uptime 2>/dev/null || true")
        appendLine("echo '===TEMP==='")
        appendLine("cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null || true")
        if (capabilities.isRaspberryPi || capabilities.hasVcgencmd) {
            appendLine("echo '===RPI==='")
            appendLine("vcgencmd measure_temp 2>/dev/null || true")
            appendLine("vcgencmd get_throttled 2>/dev/null || true")
            appendLine("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq 2>/dev/null || true")
            appendLine("tr -d '\\0' < /proc/device-tree/model 2>/dev/null || true")
        }
        appendLine("echo '===DISK==='")
        // Keep overlay rows: inside a container the root filesystem *is* an overlay.
        // The parser drops duplicate overlays and container-injected bind mounts.
        appendLine("df -P -B1 2>/dev/null | tail -n +2 | grep -vE '^(tmpfs|devtmpfs|squashfs)' || true")
        appendLine("echo '===NET==='")
        appendLine("tail -n +3 /proc/net/dev 2>/dev/null || true")
        if (capabilities.hasDocker || capabilities.hasPodman) {
            val bin = if (capabilities.hasDocker) "docker" else "podman"
            appendLine("echo '===CONTAINERS_COUNT==='")
            appendLine("$bin ps -a --format '{{.State}}' 2>/dev/null || true")
        }
        if (capabilities.hasNvidiaSmi) {
            appendLine("echo '===GPU==='")
            appendLine("nvidia-smi --query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu,power.draw --format=csv,noheader,nounits 2>/dev/null || true")
        }
        if (capabilities.hasZpool) {
            appendLine("echo '===ZFS==='")
            appendLine("zpool list -Hp -o name,health,size,alloc 2>/dev/null || true")
        }
        customProbes.forEach { probe ->
            appendLine("echo '===CUSTOM_${probe.id}==='")
            appendLine("(${probe.command}) 2>&1 | head -n 5; echo \"__EXIT__=${'$'}?\"")
        }
    }

    fun dockerContainersScript(usePodman: Boolean = false): String {
        val bin = if (usePodman) "podman" else "docker"
        return """
            echo "===PS==="
            $bin ps -a --no-trunc --format '{{.ID}}|{{.Names}}|{{.Image}}|{{.State}}|{{.Status}}|{{.Label "com.docker.compose.project"}}|{{.Label "com.docker.compose.service"}}|{{.Label "com.docker.compose.project.working_dir"}}|{{.Label "com.docker.compose.project.config_files"}}|{{.Ports}}'
            ps_status=${'$'}?
            echo "===STATS==="
            $bin stats --no-stream --format '{{.Name}}|{{.CPUPerc}}|{{.MemUsage}}'
            stats_status=${'$'}?
            if [ "${'$'}ps_status" -ne 0 ]; then exit "${'$'}ps_status"; fi
            exit "${'$'}stats_status"
        """.trimIndent()
    }

    /**
     * Machine-readable image listing for either runtime; both docker and podman support the
     * same Go-template fields here. Rows are `id|repository|tag|digest|size|createdSince`
     * with `<none>` for untagged/untagged-repository (dangling) images.
     */
    fun dockerImagesScript(usePodman: Boolean = false): String {
        val bin = if (usePodman) "podman" else "docker"
        return """
            echo "===IMAGES==="
            $bin images --format '{{.ID}}|{{.Repository}}|{{.Tag}}|{{.Digest}}|{{.Size}}|{{.CreatedSince}}'
            images_status=${'$'}?
            exit "${'$'}images_status"
        """.trimIndent()
    }

    fun systemdUnitsScript(): String = """
        units=${'$'}(systemctl list-units --type=service --all --no-pager --no-legend --plain)
        units_status=${'$'}?
        echo "===UNITS==="
        printf '%s\n' "${'$'}units" | head -n 120
        echo "===CRON==="
        crontab -l 2>/dev/null | grep -v '^#' | grep -v '^$' || true
        exit "${'$'}units_status"
    """.trimIndent()

    fun processesScript(): String = """
        processes=${'$'}(ps -eo pid,user:20,%cpu,%mem,rss,stat,etime,args --sort=-%cpu)
        processes_status=${'$'}?
        printf '%s\n' "${'$'}processes" | head -n 100
        exit "${'$'}processes_status"
    """.trimIndent()

    fun networkDetailScript(): String = """
        ifaces=${'$'}(ip -o -4 addr show)
        ifaces_status=${'$'}?
        netdev=${'$'}(tail -n +3 /proc/net/dev)
        netdev_status=${'$'}?
        ports=${'$'}(ss -tulnp)
        ports_status=${'$'}?
        echo "===IFACE==="
        printf '%s\n' "${'$'}ifaces"
        echo "===NETDEV==="
        printf '%s\n' "${'$'}netdev"
        echo "===PORTS==="
        printf '%s\n' "${'$'}ports" | tail -n +2 | head -n 60
        if [ "${'$'}ifaces_status" -ne 0 ]; then exit "${'$'}ifaces_status"; fi
        if [ "${'$'}netdev_status" -ne 0 ]; then exit "${'$'}netdev_status"; fi
        exit "${'$'}ports_status"
    """.trimIndent()
}
