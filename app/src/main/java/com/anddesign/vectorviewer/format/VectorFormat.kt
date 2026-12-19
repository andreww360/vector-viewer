package com.anddesign.vectorviewer.format

enum class VectorFormat(val label: String, val badge: String, val mimeType: String) {
    PDF("PDF", "PDF", "application/pdf"),
    AI("Adobe Illustrator", "AI", "application/illustrator"),
    EPS("Encapsulated PostScript", "EPS", "application/postscript"),
    SVG("SVG", "SVG", "image/svg+xml"),
    CDR("CorelDRAW", "CDR", "application/x-cdr"),
    DXF("AutoCAD DXF", "DXF", "image/vnd.dxf"),
    PLT("HPGL / Plotter de corte", "PLT", "application/vnd.hp-hpgl"),
    IMAGE("Imagen", "IMG", "image/*"),
    UNKNOWN("?", "?", "application/octet-stream");

    companion object {
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "jpe", "jfif", "png", "webp", "heic", "heif", "avif", "gif", "bmp")
        private val EXTENSIONS = setOf(
            "pdf", "ai", "eps", "epsf", "epsi", "ps",
            "svg", "svgz", "cdr", "cmx", "dxf", "plt", "hpgl", "hpg"
        ) + IMAGE_EXTENSIONS

        fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

        fun fromExtension(name: String): VectorFormat = when (extensionOf(name)) {
            "pdf" -> PDF
            "ai" -> AI
            "eps", "epsf", "epsi", "ps" -> EPS
            "svg", "svgz" -> SVG
            "cdr", "cmx" -> CDR
            "dxf" -> DXF
            "plt", "hpgl", "hpg" -> PLT
            in IMAGE_EXTENSIONS -> IMAGE
            else -> UNKNOWN
        }

        fun isSupportedName(name: String?): Boolean = name != null && extensionOf(name) in EXTENSIONS

        /** Etiqueta para la lista: en fotos muestra la extensión (JPG, PNG…). */
        fun badgeOf(name: String): String {
            val f = fromExtension(name)
            return if (f == IMAGE) extensionOf(name).uppercase().let { if (it == "JPEG" || it == "JPE" || it == "JFIF") "JPG" else it } else f.badge
        }

        fun fromBadge(badge: String): VectorFormat = entries.firstOrNull { it.badge == badge } ?: UNKNOWN
    }
}
