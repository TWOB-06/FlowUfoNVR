private fun showPlayback() {
    val files = recorder?.listFiles() ?: emptyList()
    if (files.isEmpty()) {
        Toast.makeText(this, "Belum ada rekaman", Toast.LENGTH_SHORT).show()
        return
    }
    val names = files.map { it.name }.toTypedArray()
    AlertDialog.Builder(this)
        .setTitle("Pilih rekaman untuk diputar")
        .setItems(names) { _, idx ->
            val f = files[idx]
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this,
                    "${applicationId}.fileprovider",
                    f
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "video/mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this,
                    "Gagal membuka: ${e.message}\nFile: ${f.absolutePath}",
                    Toast.LENGTH_LONG).show()
            }
        }
        .show()
}
