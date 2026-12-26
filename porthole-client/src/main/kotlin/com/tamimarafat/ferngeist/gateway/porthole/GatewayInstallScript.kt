package com.tamimarafat.ferngeist.gateway.porthole

private const val PART_MARKER = "ferngeist-setup:"

/** The parts of a first install, in order. The script prints [marker] when one has work to do. */
enum class GatewayInstallPart(
    internal val marker: String,
) {
    PACKAGES("${PART_MARKER}packages"),
    NODE("${PART_MARKER}node"),
    GATEWAY("${PART_MARKER}gateway"),
}

/** The latest part [output] has reached, or null when it names none. */
internal fun installPartIn(output: String): GatewayInstallPart? =
    GatewayInstallPart.entries.lastOrNull { it.marker in output }

internal fun isInstallPartMarker(line: String): Boolean = PART_MARKER in line

/**
 * Installs the newest gateway release and what agents need to run (Node.js, npm and Git) in
 * Porthole's Debian guest. The lock makes a repeated setup wait for one that is still running.
 * An installed gateway survives a failed update check, so setup also works offline.
 *
 * dpkg takes about 30 seconds per package in the guest, so nothing is installed through it: apt
 * downloads and verifies the few packages needed and tar unpacks them. dpkg does not know about
 * them, so a later `apt-get install` of one simply installs over it. Node.js comes from nodejs.org
 * because Debian's npm is over 350 packages. Stamps are written last, so a cut-off unpack is redone.
 */
internal val INSTALL_GATEWAY_SCRIPT =
    """
    set -eu
    exec 9>/usr/local/share/ferngeist-gateway.lock
    flock 9
    bin=/usr/local/bin/ferngeist-gateway
    installed=/usr/local/share/ferngeist-gateway.sha256
    packages=/usr/local/share/ferngeist-packages
    node=/usr/local/share/ferngeist-node.sha256
    base=https://github.com/arafatamim/ferngeist-acp-gateway/releases/latest/download
    nodebase=https://nodejs.org/dist/latest-v24.x
    fetch() { curl -fsSL --retry 3 --connect-timeout 20 -o "${'$'}1" "${'$'}2"; }
    if [ ! -e "${'$'}packages" ]; then
        echo "${GatewayInstallPart.PACKAGES.marker}"
        apt-get update
        apt-get install -y --no-install-recommends --download-only ca-certificates curl git
        for deb in /var/cache/apt/archives/*.deb; do
            echo "Unpacking ${'$'}{deb##*/}"
            dpkg-deb --fsys-tarfile "${'$'}deb" | tar -xf - -C / --keep-directory-symlink \
                --exclude='./usr/share/doc/*' --exclude='./usr/share/man/*' --exclude='./usr/share/locale/*'
        done
        apt-get clean
        ldconfig
        mkdir -p /etc/ssl/certs
        cat /usr/share/ca-certificates/mozilla/*.crt > /etc/ssl/certs/ca-certificates.crt
        touch "${'$'}packages"
    fi
    work=${'$'}(mktemp -d)
    trap 'rm -rf "${'$'}work"' EXIT
    cd "${'$'}work"
    if [ ! -s "${'$'}node" ]; then
        echo "${GatewayInstallPart.NODE.marker}"
        fetch SHASUMS256.txt "${'$'}nodebase/SHASUMS256.txt"
        sum=${'$'}(grep -E '^[0-9a-f]{64}  node-v[0-9.]+-linux-arm64\.tar\.gz${'$'}' SHASUMS256.txt)
        archive=${'$'}{sum##* }
        fetch "${'$'}archive" "${'$'}nodebase/${'$'}archive"
        echo "${'$'}sum" | sha256sum -c -
        tar -xzf "${'$'}archive" --no-same-owner --strip-components=1 -C /usr/local \
            --wildcards '*/bin' '*/lib' --exclude='*/npm/docs' --exclude='*/npm/man'
        rm "${'$'}archive"
        echo "${'$'}sum" > "${'$'}node"
    fi
    echo "${GatewayInstallPart.GATEWAY.marker}"
    if ! fetch SHA256SUMS "${'$'}base/SHA256SUMS"; then
        if [ -x "${'$'}bin" ]; then exit 0; fi
        exit 1
    fi
    sum=${'$'}(grep -E '^[0-9a-f]{64}  ferngeist-gateway_[^ ]*_linux_arm64\.tar\.gz${'$'}' SHA256SUMS)
    if [ -x "${'$'}bin" ] && [ "${'$'}(cat "${'$'}installed" 2>/dev/null)" = "${'$'}sum" ]; then exit 0; fi
    archive=${'$'}{sum##* }
    fetch "${'$'}archive" "${'$'}base/${'$'}archive"
    echo "${'$'}sum" | sha256sum -c -
    tar -xzf "${'$'}archive" --no-same-owner ferngeist-gateway
    install -m 755 ferngeist-gateway "${'$'}bin.new"
    mv -f "${'$'}bin.new" "${'$'}bin"
    echo "${'$'}sum" > "${'$'}installed"
    """.trimIndent()
