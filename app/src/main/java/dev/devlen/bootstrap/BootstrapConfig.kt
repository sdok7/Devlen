package dev.devlen.bootstrap

internal data class DownloadArtifact(
    val fileName: String,
    val url: String,
    val sha256: String,
    val size: Long,
)

internal data class DebianBootstrap(
    val architecture: String,
    val rootfs: DownloadArtifact,
    val packages: List<DownloadArtifact>,
)

internal object BootstrapConfig {
    const val WORK_NAME = "install-debian"
    const val ROOTFS_VERSION = "debian-bookworm-pd-v4.7.0"

    private const val TERMUX_REPO =
        "https://packages.termux.dev/apt/termux-main/pool/main"
    private const val PROOT_VERSION = "5.1.107.105"
    private const val TALLOC_VERSION = "2.6.0"
    private const val SHMEM_VERSION = "0.7"

    private fun packageArtifact(
        name: String,
        version: String,
        path: String,
        architecture: String,
        size: Long,
        sha256: String,
    ) = DownloadArtifact(
        fileName = "${name}_${version}_${architecture}.deb",
        url = "$TERMUX_REPO/$path",
        sha256 = sha256,
        size = size,
    )

    private fun packages(
        architecture: String,
        prootSize: Long,
        prootHash: String,
        tallocSize: Long,
        tallocHash: String,
        shmemSize: Long,
        shmemHash: String,
    ) = listOf(
        packageArtifact(
            name = "libtalloc",
            version = TALLOC_VERSION,
            path = "libt/libtalloc/libtalloc_${TALLOC_VERSION}_${architecture}.deb",
            architecture = architecture,
            size = tallocSize,
            sha256 = tallocHash,
        ),
        packageArtifact(
            name = "libandroid-shmem",
            version = SHMEM_VERSION,
            path = "liba/libandroid-shmem/libandroid-shmem_${SHMEM_VERSION}_${architecture}.deb",
            architecture = architecture,
            size = shmemSize,
            sha256 = shmemHash,
        ),
        packageArtifact(
            name = "proot",
            version = PROOT_VERSION,
            path = "p/proot/proot_${PROOT_VERSION}_${architecture}.deb",
            architecture = architecture,
            size = prootSize,
            sha256 = prootHash,
        ),
    )

    private fun rootfs(
        architecture: String,
        size: Long,
        sha256: String,
    ) = DownloadArtifact(
        fileName = "debian-bookworm-$architecture-pd-v4.7.0.tar.xz",
        url = "https://github.com/termux/proot-distro/releases/download/v4.7.0/" +
            "debian-bookworm-$architecture-pd-v4.7.0.tar.xz",
        sha256 = sha256,
        size = size,
    )

    private val bootstraps = mapOf(
        "aarch64" to DebianBootstrap(
            architecture = "aarch64",
            rootfs = rootfs(
                architecture = "aarch64",
                size = 42_894_344,
                sha256 = "4baa32280cc70b67e2c650777c1d974349f0cdf23afaabc305ad3bc6182b8df8",
            ),
            packages = packages(
                architecture = "aarch64",
                prootSize = 116_476,
                prootHash = "da329490a50b9708d3be17357013cb3cd1c20b84c1849b51d437cb19ea2b1439",
                tallocSize = 34_444,
                tallocHash = "9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d",
                shmemSize = 7_216,
                shmemHash = "0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6",
            ),
        ),
        "arm" to DebianBootstrap(
            architecture = "arm",
            rootfs = rootfs(
                architecture = "arm",
                size = 41_473_492,
                sha256 = "0eba2cb93261d6e73c2f3c32ed7ebe9de408ceef584c5e0c0b7e237d294f7a8d",
            ),
            packages = packages(
                architecture = "arm",
                prootSize = 108_328,
                prootHash = "6f09d7c90c516b1d83a4260fa7cb6735d3b80bb672b2a7a94cecb2f72382d72e",
                tallocSize = 32_532,
                tallocHash = "4d158f3035a909f68ee3fe52533101b9437d3ee780382c54f5e4128ee66e96dc",
                shmemSize = 6_940,
                shmemHash = "5832fd11dca9be2a288dd8fbc2b2799b289c812c7a8764f1f8234c425aa64ce5",
            ),
        ),
        "i686" to DebianBootstrap(
            architecture = "i686",
            rootfs = rootfs(
                architecture = "i686",
                size = 45_280_760,
                sha256 = "7425f5fe7f34c718428f235b9155adb782c29ce6347f704f4a93a9da195b9aa3",
            ),
            packages = packages(
                architecture = "i686",
                prootSize = 123_636,
                prootHash = "b19e0613dfbe122e7fe793df985d54f6465cb21bd23eb403522567ffcad66aa9",
                tallocSize = 34_728,
                tallocHash = "2846e31f70e646c58bb9f089522c2675e1f4117afe3114c07f21b27d945285f1",
                shmemSize = 7_176,
                shmemHash = "e9ccecee1aeed7dd70ac93bf44a6ba1bf6d4cb9559aabeb086acdc89accb4ba4",
            ),
        ),
        "x86_64" to DebianBootstrap(
            architecture = "x86_64",
            rootfs = rootfs(
                architecture = "x86_64",
                size = 45_001_300,
                sha256 = "164932ab77a0b94a8e355c9b68158a5b76d5abef89ada509488c44ff54655d61",
            ),
            packages = packages(
                architecture = "x86_64",
                prootSize = 128_880,
                prootHash = "34ffe5451db21351365202c4932b0713d668628c34aad4a04046fe2dacc9e388",
                tallocSize = 34_944,
                tallocHash = "55769ac31bb6ff4ac4ef3df9e12d4d78a48ac788047d3b45581bdcf577c93fff",
                shmemSize = 7_388,
                shmemHash = "ffa9e4c87467b158b148d0ff92dda796aa038276c2075af3269cdcdb06f25797",
            ),
        ),
    )

    fun forAndroidAbi(abi: String): DebianBootstrap? {
        val architecture = when (abi) {
            "arm64-v8a" -> "aarch64"
            "armeabi-v7a" -> "arm"
            "x86" -> "i686"
            "x86_64" -> "x86_64"
            else -> return null
        }
        return bootstraps[architecture]
    }
}
