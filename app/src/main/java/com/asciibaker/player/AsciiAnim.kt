package com.asciibaker.player

import java.io.InputStream
import java.util.zip.ZipInputStream

/** .asciianim v1 container model: manifest + layer streams.
 *
 * Limits mirror the Python decoder (validate.py): they are checked before
 * any allocation so a corrupt archive cannot OOM the phone.
 */
object Limits {
    const val MAX_W = 512
    const val MAX_H = 512
    const val MAX_LAYERS = 32
    const val MAX_FRAMES = 100_000
    const val MAX_INFLATED = 256L * 1024 * 1024
}

data class LayerMeta(
    val id: String,
    val path: String,
    val width: Int,
    val height: Int,
    val rect: DoubleArray,
    val z: Int,
    val opacity: Double,
    val fpsNum: Int,
    val fpsDen: Int,
    val frameCount: Int,
    val loop: Boolean,
)

class AsciiAnim private constructor(
    val version: Int,
    val canvasW: Int,
    val canvasH: Int,
    val cellAspect: Double,
    val glyphs: List<String>,
    val layers: List<LayerMeta>,
    val compositions: Map<String, List<String>>,
    val streams: Map<String, LayerStream>,
) {
    fun layer(id: String): LayerStream = streams[id] ?: throw KeyError("no layer $id")

    fun activeMeta(composition: String?): List<LayerMeta> {
        val ids = when {
            composition != null -> compositions[composition]
                ?: throw KeyError("unknown composition '$composition'; available: ${compositions.keys.sorted()}")
            else -> layers.map { it.id }
        }
        val order = layers.withIndex().associate { (i, m) -> m.id to i }
        val picked = layers.filter { ids.contains(it.id) }
        return picked.sortedWith(compareBy({ it.z }, { order[it.id]!! }))
    }

    companion object {
        fun open(path: String): AsciiAnim =
            java.io.File(path).inputStream().use { open(it) }

        fun open(bytes: ByteArray): AsciiAnim = bytes.inputStream().use { open(it) }

        private fun open(input: InputStream): AsciiAnim {
            var manifestText: String? = null
            val bins = HashMap<String, ByteArray>()
            val zip = ZipInputStream(input)
            var entry = zip.nextEntry
            var total = 0L
            while (entry != null) {
                val name = entry.name
                if (name.contains("..") || name.startsWith("/")) {
                    throw ValueError("unsafe zip entry: $name")
                }
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = zip.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > Limits.MAX_INFLATED) {
                        throw ValueError("inflated size exceeds ${Limits.MAX_INFLATED}")
                    }
                    buf.write(chunk, 0, n)
                }
                when {
                    name == "manifest.json" -> manifestText = buf.toString(Charsets.UTF_8)
                    name.startsWith("layers/") -> bins[name] = buf.toByteArray()
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
            val manifest = manifestText?.let(Json::obj)
                ?: throw ValueError("bundle has no manifest.json")
            return fromManifest(manifest, bins)
        }

        @Suppress("UNCHECKED_CAST")
        fun fromManifest(manifest: Map<String, Any?>, bins: Map<String, ByteArray>): AsciiAnim {
            val version = (manifest["version"] as? Number)?.toInt()
                ?: throw ValueError("manifest has no version")
            if (version != 1) throw ValueError("unsupported format version $version")
            val canvas = manifest["canvas"] as Map<String, Any?>
            val cw = (canvas["width"] as? Number)?.toInt() ?: 0
            val ch = (canvas["height"] as? Number)?.toInt() ?: 0
            if (cw <= 0 || ch <= 0 || cw > Limits.MAX_W || ch > Limits.MAX_H) {
                throw ValueError("canvas ${cw}x${ch} outside 1..${Limits.MAX_W}")
            }
            val font = manifest["font"] as? Map<String, Any?>
            val aspect = (font?.get("cellAspect") as? Number)?.toDouble() ?: 0.5
            val glyphs = (manifest["glyphs"] as? List<String>)
                ?: throw ValueError("manifest has no glyphs")
            val layerList = manifest["layers"] as? List<Map<String, Any?>>
                ?: throw ValueError("manifest has no layers")
            if (layerList.isEmpty() || layerList.size > Limits.MAX_LAYERS) {
                throw ValueError("layer count ${layerList.size} outside 1..${Limits.MAX_LAYERS}")
            }
            val comps = HashMap<String, List<String>>()
            (manifest["compositions"] as? Map<String, Any?>)?.forEach { (k, v) ->
                comps[k] = (v as List<*>).map { it as String }
            }
            val metas = ArrayList<LayerMeta>(layerList.size)
            val streams = HashMap<String, LayerStream>()
            for (lm in layerList) {
                val w = (lm["width"] as? Number)?.toInt() ?: 0
                val h = (lm["height"] as? Number)?.toInt() ?: 0
                val fc = (lm["frameCount"] as? Number)?.toInt() ?: 0
                checkLimits(w, h, fc, 1)
                val meta = LayerMeta(
                    id = lm["id"] as String,
                    path = lm["path"] as String,
                    width = w, height = h,
                    rect = (lm["rect"] as List<*>).map { (it as Number).toDouble() }.toDoubleArray(),
                    z = (lm["z"] as? Number)?.toInt() ?: 0,
                    opacity = (lm["opacity"] as? Number)?.toDouble() ?: 1.0,
                    fpsNum = (lm["fpsNum"] as? Number)?.toInt() ?: 1,
                    fpsDen = (lm["fpsDen"] as? Number)?.toInt() ?: 1,
                    frameCount = fc,
                    loop = lm["loop"] as? Boolean ?: true,
                )
                val bin = bins[meta.path] ?: throw ValueError("missing stream ${meta.path}")
                metas.add(meta)
                streams[meta.id] = LayerStream(bin, w, h, fc)
            }
            return AsciiAnim(version, cw, ch, aspect, glyphs, metas, comps, streams)
        }

        private fun checkLimits(w: Int, h: Int, frames: Int, layers: Int) {
            if (w <= 0 || h <= 0 || w > Limits.MAX_W || h > Limits.MAX_H) {
                throw ValueError("grid ${w}x${h} outside 1..${Limits.MAX_W}")
            }
            if (frames <= 0 || frames > Limits.MAX_FRAMES) {
                throw ValueError("frameCount $frames outside 1..${Limits.MAX_FRAMES}")
            }
            if (layers > Limits.MAX_LAYERS) throw ValueError("too many layers")
        }
    }
}

class KeyError(message: String) : Exception(message)
class ValueError(message: String) : Exception(message)