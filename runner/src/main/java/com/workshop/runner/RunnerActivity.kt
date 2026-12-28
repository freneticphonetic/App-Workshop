package com.workshop.runner

import android.os.Bundle
import android.util.AtomicFile
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import com.example.engine.*
import com.example.ui.screens.WorkshopRunnerScreen
import com.example.ui.theme.WorkshopTheme
import java.io.File

class RunnerActivity : ComponentActivity() {
  private lateinit var project: WorkshopProject
  private var state by mutableStateOf<RuntimeState?>(null)
  private lateinit var recordsFile: AtomicFile

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    recordsFile = AtomicFile(File(filesDir, "records.json"))
    val loaded = runCatching {
      val source = assets.open("project.json").bufferedReader().use { it.readText() }
      val original = ProjectSerializer.fromJson(source)
      val saved = if (recordsFile.baseFile.exists()) ProjectSerializer.fromJson(recordsFile.openRead().bufferedReader().use { it.readText() }) else null
      project = if(saved!=null) DrawingOperations.merge(AuthoringOperations.mergeChildren(original,AuthoringOperations.children(saved.objects)),saved.objects.filter{it.kind==ObjectKind.DRAWING_SURFACE}.mapNotNull{ o -> o.properties[DrawingOperations.STORED]?.asString()?.let{o.id to it}}.toMap()+(DrawingOperations.STAGE to saved.stageDrawing)).copy(records=saved.records,variables=original.variables.map{v->if(v.persistent) v.copy(storedValue=saved.variables.firstOrNull{it.id==v.id}?.storedValue ?: v.storedValue) else v}) else original
      accept(WorkshopRuntime.startProject(project))
    }
    setContent {
      WorkshopTheme {
        val current = state
        if (loaded.isFailure || current == null) Text("Unable to open project: ${loaded.exceptionOrNull()?.message ?: "Unknown error"}")
        else WorkshopRunnerScreen(
          project = project, runtimeState = current, standalone = true,
          onStop = { finish() },
          onReset = { accept(WorkshopRuntime.startProject(project.copy(records = state!!.records))) },
          onTapObject = { id -> accept(WorkshopRuntime.onObjectTapped(state!!, project.rules, id)) },
          onChangeValue = { id, value -> accept(WorkshopRuntime.onObjectValueChanged(state!!, project.rules, id, value)) },
          onTouch = { id,trigger,payload -> accept(WorkshopRuntime.onTouch(state!!,project.rules,id,trigger,payload)) },
          onDragObject = { id, x, y -> accept(WorkshopRuntime.onObjectDraggedBy(state!!, id, x, y)) },
          onTickFrame = { dt, height -> accept(WorkshopRuntime.stepFrame(state!!, project.rules, dt, height)) },
          onAuthoringSelect = { id -> accept(AuthoringOperations.select(state!!,id)) },
          onAuthoringInspect = { accept(AuthoringOperations.inspect(state!!,AuthoringOperations.SELECTED)) },
          onAuthoringDismiss = { val c=state!!;accept(c.copy(authoring=c.authoring.copy(inspectId=null))) },
          onAuthoringApply = { obj -> accept(AuthoringOperations.applyInspector(state!!,obj)) },
        )
      }
    }
  }

  private fun accept(next: RuntimeState) {
    val old = state
    val saved = next.authoring.savedChildren
    val saveObjects = saved!=null && next.authoring.saveRevision!=old?.authoring?.saveRevision
    if (VariablePersistence.changed(project,next) || next.records != (old?.records ?: project.records) || saveObjects || next.drawingRevision != (old?.drawingRevision ?: 0L)) {
      val updated=VariablePersistence.merge(DrawingOperations.merge(if(saveObjects)AuthoringOperations.mergeChildren(project,saved!!) else project,next.savedDrawings).copy(records=next.records),next)
      var stream: java.io.FileOutputStream? = null
      try {
        stream = recordsFile.startWrite()
        stream.write(ProjectSerializer.toJson(updated).toByteArray(Charsets.UTF_8))
        recordsFile.finishWrite(stream)
        project=updated
      } catch (e: Exception) {
        stream?.let { recordsFile.failWrite(it) }
        state=next.copy(drawingRevision=old?.drawingRevision ?: 0L,savedDrawings=old?.savedDrawings.orEmpty(),authoring=next.authoring.copy(saveRevision=old?.authoring?.saveRevision ?: 0, savedChildren=old?.authoring?.savedChildren),messages=(next.messages+RuntimeMessage(text="Save failed: ${e.message}")).takeLast(4),soundQueue=emptyList())
        return
      }
    }
    next.soundQueue.forEach { (frequency, duration) -> ToneSynthesizer.playTone(frequency, duration) }
    state = next.copy(soundQueue = emptyList())
  }
}
