package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import com.example.source.SourceRepositoryStore
import com.example.source.SourceProject
import com.example.ui.screens.SourceRepositoryScreen
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.build.OfflineApkBuilder
import com.example.engine.WorkshopProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.ProjectSerializer
import com.example.ui.WorkshopViewModel
import com.example.ui.screens.WorkshopEditorScreen
import com.example.ui.screens.WorkshopHomeScreen
import com.example.ui.screens.WorkshopRunnerScreen
import com.example.ui.theme.WorkshopTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      WorkshopTheme {
        val vm: WorkshopViewModel = viewModel()
        val state by vm.uiState.collectAsStateWithLifecycle()
        val snackbarHostState = remember { SnackbarHostState() }

        LaunchedEffect(state.statusToast) {
          val msg = state.statusToast
          if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
          }
        }

        val scope = rememberCoroutineScope()
        var pendingApk by remember { mutableStateOf<WorkshopProject?>(null) }
        var buildingApk by remember { mutableStateOf(false) }
        val exportApkLauncher = rememberLauncherForActivityResult(
          ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
        ) { uri ->
          val project = pendingApk
          pendingApk = null
          if (uri != null && project != null) {
            buildingApk = true
            scope.launch {
              try {
                withContext(Dispatchers.IO) {
                  val apk = java.io.File.createTempFile("workshop-", ".apk", cacheDir)
                  try {
                    OfflineApkBuilder.build(this@MainActivity, project, apk)
                    val out = contentResolver.openOutputStream(uri) ?: error("Could not open destination")
                    out.use { dest -> apk.inputStream().use { it.copyTo(dest) } }
                  } finally { apk.delete() }
                }
                vm.showToast("APK built and signature verified")
              } catch (e: Exception) {
                vm.showToast("APK build failed: ${e.message}")
              } finally { buildingApk = false }
            }
          }
        }
        if (buildingApk) {
          AlertDialog(
            onDismissRequest = {},
            title = { Text("Building Android APK") },
            text = { Column {
              Text("Packaging your project, signing locally, and verifying the result.")
              Spacer(Modifier.height(16.dp))
              LinearProgressIndicator(Modifier.fillMaxWidth())
            } },
            confirmButton = {},
          )
        }

        val sourceStore = remember { SourceRepositoryStore(applicationContext) }
        var sourceProjects by remember { mutableStateOf(sourceStore.list()) }
        var activeSource by remember { mutableStateOf<SourceProject?>(null) }
        var showImportChoice by remember { mutableStateOf(false) }
        var showImportUrl by remember { mutableStateOf(false) }
        var urlDraft by remember { mutableStateOf("") }
        var importing by remember { mutableStateOf(false) }
        val importSourceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
          if (uri != null) {
            importing=true
            scope.launch {
              try {
                val project = withContext(Dispatchers.IO) {
                  val name=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst()) it.getString(0) else null } ?: "Android project.zip"
                  contentResolver.openInputStream(uri)?.use { sourceStore.importZip(it,name) } ?: error("Cannot open archive")
                }
                sourceProjects=sourceStore.list();activeSource=project
              } catch(e:Exception){vm.showToast("Import failed: ${e.message}")} finally {importing=false}
            }
          }
        }
        if(importing) AlertDialog(onDismissRequest={},title={Text("Importing Android source")},text={LinearProgressIndicator(Modifier.fillMaxWidth())},confirmButton={})
        // Storage Access Framework: user-selected project files only.
        val exportJsonLauncher =
          rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
          ) { uri ->
            val project = state.activeProject
            if (uri != null && project != null) {
              runCatching {
                contentResolver.openOutputStream(uri)?.use { out ->
                  out.write(ProjectSerializer.toJson(project).toByteArray(Charsets.UTF_8))
                }
                vm.showToast("Saved JSON project bundle")
              }.onFailure { vm.showToast("Save failed: ${it.message}") }
            }
          }

        val importJsonLauncher =
          rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
              runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                  vm.importProjectJson(reader.readText())
                }
              }.onFailure { vm.showToast("Could not read file") }
            }
          }

        if(showImportChoice) AlertDialog(onDismissRequest={showImportChoice=false},title={Text("Import project")},text={
          Column {
            TextButton(onClick={showImportChoice=false;importJsonLauncher.launch(arrayOf("application/json","*/*"))}) { Text("Workshop project (JSON)") }
            TextButton(onClick={showImportChoice=false;importSourceLauncher.launch(arrayOf("application/zip","application/octet-stream","*/*"))}) { Text("Android source archive (ZIP)") }
            TextButton(onClick={showImportChoice=false;showImportUrl=true}) { Text("Public GitHub repository / HTTPS ZIP URL") }
          }
        },confirmButton={TextButton(onClick={showImportChoice=false}){Text("Cancel")}})
        if(showImportUrl) AlertDialog(onDismissRequest={showImportUrl=false},title={Text("Import repository")},text={
          Column { Text("Optional internet download. GitHub default branch or direct HTTPS ZIP archive; no account required.")
            OutlinedTextField(value=urlDraft,onValueChange={urlDraft=it},label={Text("HTTPS URL")},singleLine=true,modifier=Modifier.fillMaxWidth())
          }
        },confirmButton={TextButton(enabled=urlDraft.isNotBlank(),onClick={
          showImportUrl=false;importing=true
          scope.launch {try{val project=withContext(Dispatchers.IO){sourceStore.importUrl(urlDraft)};sourceProjects=sourceStore.list();activeSource=project}
            catch(e:Exception){vm.showToast("Import failed: ${e.message}")}finally{importing=false}}
        }){Text("Import")}},dismissButton={TextButton(onClick={showImportUrl=false}){Text("Cancel")}})
        Box(modifier = Modifier.fillMaxSize()) {
          val activeProject = state.activeProject
          val runtime = state.runtimeState

          when {
              activeSource != null -> SourceRepositoryScreen(activeSource!!, sourceStore, onBack = { activeSource=null })
              activeProject != null && state.isRunning && runtime != null -> {
                WorkshopRunnerScreen(
                  project = activeProject,
                  runtimeState = runtime,
                  onStop = { vm.stopRunner(persistRecords = true) },
                  onReset = vm::resetRunner,
                  onTapObject = vm::tapObjectInRun,
                  onChangeValue = vm::changeValueInRun,
                  onDragObject = vm::dragObjectInRun,
                  onTouch = vm::touchInRun,
                  onTickFrame = vm::stepGameFrame,
                  onAuthoringSelect=vm::selectAuthoredObject,
                  onAuthoringInspect=vm::inspectAuthoredObject,
                  onAuthoringDismiss=vm::dismissAuthoredInspector,
                  onAuthoringApply=vm::applyAuthoredInspector,
                )
              }

              activeProject != null -> {
                WorkshopEditorScreen(
                  project = activeProject,
                  selectedObjectId = state.selectedObjectId,
                  activeStage = state.activeStage,
                  reusableComponents = state.reusableComponents,
                  settings = state.settings,
                  onBack = vm::closeProject,
                  onSelectStage = vm::setStage,
                  onRunProject = vm::startRunner,
                  onRenameProject = vm::renameActiveProject,
                  onSelectObject = vm::selectObject,
                  onAddObject = vm::addObject,
                  onAddReusableComponent = vm::addFromReusableComponent,
                  onMoveObject = vm::moveObject,
                  onUpdateObject = vm::updateObject,
                  onDeleteObject = vm::deleteObject,
                  onSaveAsReusable = vm::saveObjectAsReusable,
                  onSetFullScreen=vm::setFullScreen,onDuplicateObject=vm::duplicateObject,
                  onAddTable = vm::addTable,
                  onAddField = vm::addFieldToTable,
                  onDeleteTable = vm::deleteTable,
                  onAddRecord = vm::addRecord,
                  onDeleteRecord = vm::deleteRecord,
                  onAddBinding = vm::addPropertyBinding,
                  onDeleteRelationship = vm::deleteRelationship,
                  onUpsertRule = vm::upsertRule,
                  onDeleteRule = vm::deleteRule,
                  onAddVariable = vm::addVariable,
                  onDeleteVariable = vm::deleteVariable,
                  onApplyRawJson = vm::applyRawJsonEdit,
                  onDeleteReusable = vm::deleteReusableComponent,
                  onExportApk = {
                    if (!buildingApk) {
                      pendingApk = activeProject
                      val slug = activeProject.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "project" }
                      exportApkLauncher.launch("${slug}.apk")
                    } else vm.showToast("An APK build is already running")
                  },
                  onExportJson = {
                    val slug = activeProject.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "project" }
                    exportJsonLauncher.launch("${slug}.workshop.json")
                  },

                )
              }

              else -> {
                WorkshopHomeScreen(
                  projects = state.projects,
                  sourceProjects = sourceProjects,
                  onOpenSource = { activeSource=it },
                  settings = state.settings,
                  onOpenProject = vm::openProject,
                  onCreateProject = vm::createProject,
                  onDuplicateProject = vm::duplicateProject,
                  onDeleteProject = vm::deleteProject,
                  onImportJson = { showImportChoice=true },
                  onToggleGridSnap = vm::toggleGridSnap,
                  onToggleSound = vm::toggleSoundEffects,
                  onToggleHints = vm::toggleLearningHints,
                )
              }
            }
          SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
          )
        }
      }
    }
  }
}
