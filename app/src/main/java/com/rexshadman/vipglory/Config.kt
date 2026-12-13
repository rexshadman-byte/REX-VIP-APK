package com.rexshadman.vipglory

object Config {
    // ===== শুধু এই ২টা লাইন বদলাতে হবে =====
    const val OWNER = "rexshadman-byte"   // আপনার GitHub username
    const val REPO = "REX-VIP-APK"          // আপনার public repository নাম
    // =======================================

    const val BRANCH = "main"
    const val RELEASE_DIR = "release"
    const val TELEGRAM = "https://t.me/rexshadmanapi"     // Updates চ্যানেল
    const val SUPPORT = "https://t.me/rexofficial_owner"      // Support চ্যাট — আলাদা লিংক হলে এখানে বদলান

    val isConfigured: Boolean
        get() = OWNER != "YOUR_GITHUB_USERNAME" && REPO != "YOUR_REPO_NAME"
}
