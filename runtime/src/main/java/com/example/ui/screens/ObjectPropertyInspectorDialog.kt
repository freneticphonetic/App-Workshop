package com.example.ui.screens

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engine.ExpressionEvaluator
import com.example.engine.ObjectKind
import com.example.engine.PropertyValue
import com.example.engine.ReusableComponent
import com.example.engine.WorkshopObject
import com.example.engine.WorkshopProject
import com.example.ui.components.WorkshopStageObjectItem
import com.example.ui.theme.WorkshopBorder
import com.example.ui.theme.WorkshopCard
import com.example.ui.theme.WorkshopCardElevated
import com.example.ui.theme.WorkshopCoral
import com.example.ui.theme.WorkshopSurface
import com.example.ui.theme.WorkshopTextMuted
import com.example.ui.theme.WorkshopTextSecondary
import com.example.ui.theme.WorkshopViolet
import com.example.ui.theme.accentColorForToken

@Composable
fun ObjectPropertyInspectorDialog(
  obj: WorkshopObject,
  project: WorkshopProject,
  onDismiss: () -> Unit,
  onSave: (WorkshopObject) -> Unit,
) {
  var name by remember(obj.id) { mutableStateOf(obj.name) }
  var widthFrac by remember(obj.id) { mutableStateOf(obj.widthFraction) }
  var heightDp by remember(obj.id) { mutableStateOf(obj.heightDp) }
  var fillHeight by remember(obj.id) { mutableStateOf(obj.fillHeight) }
  var exactWidth by remember(obj.id) { mutableStateOf((obj.widthFraction*100f).toString()) }
  var exactHeight by remember(obj.id) { mutableStateOf(obj.heightDp.toString()) }
  var rotation by remember(obj.id) { mutableStateOf(obj.rotationDegrees.toString()) }
  var xFraction by remember(obj.id) { mutableStateOf(obj.x) }
  var yFraction by remember(obj.id) { mutableStateOf(obj.y) }
  var props by remember(obj.id) { mutableStateOf(obj.properties) }
  var customKey by remember { mutableStateOf("") }
  var customVal by remember { mutableStateOf("") }

  val colorTokens = listOf("violet", "cyan", "mint", "amber", "coral", "slate")
  val shapes = listOf("orb", "star", "gem", "block")

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = WorkshopSurface,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Inspect: ${obj.kind.displayName}")
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Close") }
      }
    },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Object Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("inspector_name_input"),
        )

        // Color swatches
        Text("Accent Color", style = MaterialTheme.typography.labelSmall, color = WorkshopTextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          val curColor = props["color"]?.asString() ?: "violet"
          colorTokens.forEach { tok ->
            val c = accentColorForToken(tok)
            Box(
              modifier =
                Modifier.size(32.dp)
                  .clip(CircleShape)
                  .background(c)
                  .clickable { props = props + ("color" to PropertyValue.ColorVal(tok)) }
                  .padding(4.dp),
              contentAlignment = Alignment.Center,
            ) {
              if (curColor == tok) {
                Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(Color(0xFF0B0A10)))
              }
            }
          }
        }

        // Shape selector for sprites/obstacles
        if (obj.kind == ObjectKind.SPRITE || obj.kind == ObjectKind.OBSTACLE) {
          Text("Sprite Shape", style = MaterialTheme.typography.labelSmall, color = WorkshopTextSecondary)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val curShape = props["shape"]?.asString() ?: "orb"
            shapes.forEach { sh ->
              FilterChip(
                selected = curShape == sh,
                onClick = { props = props + ("shape" to PropertyValue.TextVal(sh)) },
                label = { Text(sh) },
              )
            }
          }
        }

        // Table selector for Record List
        if (obj.kind == ObjectKind.RECORD_LIST && project.tables.isNotEmpty()) {
          Text("Bound Data Type", style = MaterialTheme.typography.labelSmall, color = WorkshopTextSecondary)
          val curTable = props["tableId"]?.asString() ?: ""
          Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            project.tables.forEach { tbl ->
              FilterChip(
                selected = curTable == tbl.id,
                onClick = {
                  props =
                    props +
                      ("tableId" to PropertyValue.TextVal(tbl.id)) +
                      ("title" to PropertyValue.TextVal(tbl.name))
                },
                label = { Text(tbl.name) },
              )
            }
          }
        }

        // Editable property fields
        props.entries
          .filter { it.key != com.example.engine.DrawingOperations.STORED && it.key != "color" && it.key != "shape" && it.key != "tableId" }
          .forEach { (k, v) ->
            when (v) {
              is PropertyValue.BoolVal -> {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(k, style = MaterialTheme.typography.bodyMedium)
                  Switch(
                    checked = v.value,
                    onCheckedChange = { props = props + (k to PropertyValue.BoolVal(it)) },
                  )
                }
              }
              is PropertyValue.NumberVal -> {
                OutlinedTextField(
                  value = v.asString(),
                  onValueChange = { txt ->
                    val parsed = txt.toDoubleOrNull()
                    if (parsed != null) props = props + (k to PropertyValue.NumberVal(parsed))
                    else if (txt.isEmpty() || txt == "-") {
                      props = props + (k to PropertyValue.NumberVal(0.0))
                    }
                  },
                  label = { Text("$k (number)") },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth(),
                )
              }
              else -> {
                OutlinedTextField(
                  value = v.asString(),
                  onValueChange = { props = props + (k to PropertyValue.TextVal(it)) },
                  label = { Text(k) },
                  modifier = Modifier.fillMaxWidth(),
                )
              }
            }
          }

        Text("Horizontal position (${(xFraction * 100).toInt()}%)",style=MaterialTheme.typography.labelSmall)
        Slider(value=xFraction.coerceIn(0f,1f),onValueChange={xFraction=it},valueRange=0f..1f)
        Text("Vertical position (${(yFraction * 100).toInt()}%)",style=MaterialTheme.typography.labelSmall)
        Slider(value=yFraction.coerceIn(0f,1f),onValueChange={yFraction=it},valueRange=0f..1f)
        Text("Width (${(widthFrac * 100).toInt()}%)", style = MaterialTheme.typography.labelSmall)
        OutlinedTextField(exactWidth,{exactWidth=it;it.toFloatOrNull()?.takeIf{n->n.isFinite()}?.let{n->widthFrac=(n/100f).coerceIn(.01f,1f)}},label={Text("Width (%)")},singleLine=true,modifier=Modifier.fillMaxWidth())
        TextButton(onClick={widthFrac=1f;exactWidth="100";xFraction=0f}) { Text("Full width") }
        OutlinedTextField(exactHeight,{exactHeight=it;it.toFloatOrNull()?.takeIf{n->n.isFinite()}?.let{n->heightDp=n.coerceIn(1f,4000f)}},label={Text("Height (dp, 1–4000)")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!fillHeight)
        Row(verticalAlignment=Alignment.CenterVertically) {
          Text("Fill available height",modifier=Modifier.weight(1f))
          Switch(checked=fillHeight,onCheckedChange={fillHeight=it})
        }
        OutlinedTextField(rotation,{rotation=it},label={Text("Rotation (degrees)")},singleLine=true,modifier=Modifier.fillMaxWidth())

        HorizontalDivider(color = WorkshopBorder)
        Text("Add Custom Property", style = MaterialTheme.typography.labelSmall, color = WorkshopViolet)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = customKey,
            onValueChange = { customKey = it },
            label = { Text("Key") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          OutlinedTextField(
            value = customVal,
            onValueChange = { customVal = it },
            label = { Text("Value") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = {
              val ck = customKey.trim()
              if (ck.isNotEmpty()) {
                val num = customVal.toDoubleOrNull()
                props =
                  props +
                    (ck to
                      if (num != null) PropertyValue.NumberVal(num)
                      else PropertyValue.TextVal(customVal))
                customKey = ""
                customVal = ""
              }
            }
          ) { Text("Add") }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSave(
            obj.copy(
              name = name.trim().ifEmpty { obj.name },
              x = xFraction,
              y = yFraction,
              widthFraction = widthFrac,
              heightDp = heightDp,
              rotationDegrees=rotation.toFloatOrNull()?.takeIf{it.isFinite()}?.rem(360f) ?: obj.rotationDegrees,
              fillHeight=fillHeight,
              properties = props,
            )
          )
        },
        modifier = Modifier.testTag("save_inspector_button"),
      ) {
        Text("Apply")
      }
    },
  )
}
