package com.example.engine

import org.json.JSONArray

/** Surface-local coordinates (0..1), bounded immutable drawing state. */
data class DrawingPoint(val x: Double, val y: Double)
data class DrawingStroke(val color: String, val width: Double, val points: List<DrawingPoint>)
data class DrawingDocument(val strokes: List<DrawingStroke> = emptyList(), val active: Boolean = false, val redoStrokes: List<DrawingStroke> = emptyList()) {
  fun begin(point: DrawingPoint, color: String, width: Double): DrawingDocument {
    if (strokes.size >= 256 || strokes.sumOf { it.points.size } >= 16384) return copy(active = false)
    return copy(strokes = strokes + DrawingStroke(color.take(32), width.takeIf{it.isFinite()}?.coerceIn(0.5,64.0) ?: 4.0, listOf(point)), active = true, redoStrokes = emptyList())
  }
  fun append(point: DrawingPoint): DrawingDocument {
    if (!active || strokes.isEmpty() || strokes.sumOf { it.points.size } >= 16384) return this
    val last = strokes.last()
    if (last.points.lastOrNull() == point) return this
    return copy(strokes = strokes.dropLast(1) + last.copy(points = last.points + point))
  }
  fun end() = copy(active = false)
  fun cancel() = if(active && strokes.isNotEmpty()) copy(strokes=strokes.dropLast(1), active=false) else this
  fun undo() = if(strokes.isEmpty()) this else copy(strokes=strokes.dropLast(1), active=false, redoStrokes=redoStrokes+strokes.last())
  fun redo() = if(redoStrokes.isEmpty()) this else copy(strokes=strokes+redoStrokes.last(), active=false, redoStrokes=redoStrokes.dropLast(1))
  fun encode(): String = JSONArray().apply {
    strokes.forEach { s -> put(JSONArray().put(s.color).put(s.width).put(JSONArray().apply {
      s.points.forEach { p -> put(JSONArray().put(p.x).put(p.y)) }
    })) }
  }.toString()
  companion object {
    fun decode(raw: String): DrawingDocument = runCatching {
      require(raw.length <= 1_000_000)
      val a=JSONArray(raw); require(a.length() <= 256)
      var count=0
      DrawingDocument(List(a.length()) { i ->
        val s=a.getJSONArray(i); val points=s.getJSONArray(2)
        count+=points.length(); require(count<=16384)
        DrawingStroke(s.getString(0).take(32), s.getDouble(1).coerceIn(0.5,64.0),
          List(points.length()) { j -> points.getJSONArray(j).let { DrawingPoint(it.getDouble(0).coerceIn(0.0,1.0),it.getDouble(1).coerceIn(0.0,1.0)) } })
      })
    }.getOrDefault(DrawingDocument())
  }
}
object DrawingOperations {
  const val STAGE = "@stage"
  const val STORED = "savedDrawing"
  fun load(project: WorkshopProject): Map<String, DrawingDocument> =
    project.objects.filter { it.kind == ObjectKind.DRAWING_SURFACE }.associate { it.id to DrawingDocument.decode(it.properties[STORED]?.asString() ?: "[]") } + (STAGE to DrawingDocument.decode(project.stageDrawing.ifBlank { "[]" }))
  fun merge(project: WorkshopProject, saved: Map<String, String>): WorkshopProject =
    project.copy(stageDrawing=saved[STAGE] ?: project.stageDrawing, objects=project.objects.map { o ->
      if (o.kind==ObjectKind.DRAWING_SURFACE && o.id in saved) o.copy(properties=o.properties+(STORED to PropertyValue.TextVal(saved.getValue(o.id)))) else o
    })
}
