package com.example.engine

/** Native metadata shared by editor, validation, and readable program descriptions.
 * Target-specific execution stays in the existing interpreter. No downloaded plugins. */
object CapabilityRegistry {
  enum class Target { NONE, OBJECT, DRAWING, TABLE, VARIABLE, BEHAVIOR, CANVAS }
  enum class ValueType { TEXT, NUMBER, BOOLEAN, COLOR, RECORD_ID, ANY }
  data class Argument(val slot:String,val label:String,val type:ValueType)
  data class Action(val id:ActionType,val target:Target,val args:List<Argument> = emptyList(),val minVersion:Int=1)
  private fun arg(slot:String,label:String,type:ValueType=ValueType.ANY)=Argument(slot,label,type)
  private val coordinate=listOf(arg("expression","Horizontal coordinate",ValueType.NUMBER),arg("secondaryExpr","Vertical coordinate",ValueType.NUMBER))
  private val drawing=setOf(ActionType.BEGIN_PATH,ActionType.APPEND_POINT,ActionType.END_PATH,ActionType.CLEAR_DRAWING,ActionType.UNDO_DRAWING,ActionType.REDO_DRAWING,ActionType.CANCEL_PATH,ActionType.SAVE_DRAWING)
  val actions:List<Action> = ActionType.entries.map { id ->
    val target=when(id) {
      in drawing -> Target.DRAWING
      ActionType.CREATE_RECORD,ActionType.UPDATE_RECORD,ActionType.DELETE_RECORD,ActionType.FOR_EACH_RECORD -> Target.TABLE
      ActionType.CALL_BEHAVIOR -> Target.BEHAVIOR
      ActionType.SET_VARIABLE,ActionType.SET_SESSION_VALUE,ActionType.SET_LOCAL_VALUE -> Target.VARIABLE
      ActionType.CREATE_OBJECT -> Target.CANVAS
      ActionType.SET_PROPERTY,ActionType.INCREMENT_PROPERTY,ActionType.MOVE_OBJECT,ActionType.CLEAR_INPUT,ActionType.SELECT_OBJECT,ActionType.OPEN_INSPECTOR,ActionType.DELETE_OBJECT -> Target.OBJECT
      else -> Target.NONE
    }
    val arguments=when(id) {
      ActionType.BEGIN_PATH,ActionType.APPEND_POINT,ActionType.MOVE_OBJECT -> coordinate
      ActionType.SET_PROPERTY,ActionType.SET_VARIABLE,ActionType.SET_SESSION_VALUE,ActionType.SET_LOCAL_VALUE,ActionType.SHOW_MESSAGE -> listOf(arg("expression","Value"))
      ActionType.INCREMENT_PROPERTY -> listOf(arg("expression","Amount",ValueType.NUMBER))
      ActionType.CALL_BEHAVIOR -> listOf(arg("expression","Input"),arg("secondaryExpr","Target object ID",ValueType.TEXT))
      ActionType.UPDATE_RECORD -> listOf(arg("expression","Record ID",ValueType.RECORD_ID),arg("secondaryExpr","New field value"))
      ActionType.DELETE_RECORD -> listOf(arg("expression","Record ID",ValueType.RECORD_ID))
      ActionType.PLAY_TONE -> listOf(arg("expression","Frequency (Hz)",ValueType.NUMBER),arg("secondaryExpr","Duration (ms)",ValueType.NUMBER))
      ActionType.REPEAT -> listOf(arg("repeatCountExpr","Count",ValueType.NUMBER))
      ActionType.IF_ELSE -> listOf(arg("expression","Left value"),arg("secondaryExpr","Right value"))
      else -> emptyList()
    }
    Action(id,target,arguments,if(id in setOf(ActionType.CALL_BEHAVIOR,ActionType.SET_LOCAL_VALUE,ActionType.UPDATE_RECORD,ActionType.DELETE_RECORD,ActionType.FOR_EACH_RECORD)) 5 else 1)
  }
  val events get()=EventTrigger.entries
  private val actionsById=actions.associateBy{it.id}
  fun action(id:ActionType)=actionsById.getValue(id)
  fun newExpression(expr:String)=Regex("(?i)\\b(and|or|not|eq|gt|lt|distance|recordfield)\\s*\\(").containsMatchIn(expr)
  fun requiresV5(steps:List<ActionStep>):Boolean=steps.any{newExpression(it.expression) || newExpression(it.secondaryExpr) || newExpression(it.repeatCountExpr) || it.fieldMappings.values.any(::newExpression) || action(it.type).minVersion>=5 || (it.type==ActionType.IF_ELSE && it.propertyKey==ConditionOp.IS_TRUE.name) || requiresV5(it.nestedSteps) || requiresV5(it.elseSteps)}
  data class Operand(val expression:String,val label:String,val type:ValueType)
  private fun locals(steps:List<ActionStep>):List<String> = steps.flatMap{(if(it.type==ActionType.SET_LOCAL_VALUE) listOf(it.targetId) else emptyList())+locals(it.nestedSteps)+locals(it.elseSteps)}
  fun operands(project:WorkshopProject):List<Operand> =
    TouchCapabilities.inputs.map{Operand(it.name,it.meaning,when(it.type){"number"->ValueType.NUMBER;"boolean"->ValueType.BOOLEAN;else->ValueType.TEXT})}+
      project.rules.flatMap{locals(it.actions)}.distinct().map{Operand(it,"Local: $it",ValueType.ANY)}+
      project.variables.map{Operand(it.name,it.name,when(it.valueType){"Number"->ValueType.NUMBER;"Yes / No"->ValueType.BOOLEAN;"Text"->ValueType.TEXT;"Color"->ValueType.COLOR;else->ValueType.ANY})}+
      project.tables.flatMap{ table->table.fields.map{field->Operand("\""+field.name+"\"","Field: ${table.name}.${field.name}",ValueType.TEXT)}}+
      project.objects.flatMap{obj->obj.properties.map{(k,v)->Operand("${obj.id}.$k","${obj.name}.$k",when(v){is PropertyValue.NumberVal->ValueType.NUMBER;is PropertyValue.BoolVal->ValueType.BOOLEAN;is PropertyValue.ColorVal->ValueType.COLOR;else->ValueType.TEXT})}}+
      listOf(Operand("behaviorInput","Behavior input",ValueType.ANY),Operand("behaviorTarget","Behavior target ID",ValueType.TEXT),Operand("recordId","Current record ID",ValueType.RECORD_ID),Operand("true","True",ValueType.BOOLEAN),Operand("false","False",ValueType.BOOLEAN))
  fun validVariableValue(type:String,value:String):Boolean=when(type){
    "Number" -> value.toDoubleOrNull()?.isFinite()==true
    "Yes / No" -> value.lowercase() in setOf("true","false","0","1")
    "Color" -> value.isNotBlank()
    else -> true
  }
  fun validFieldValue(field:DataField,value:String,records:List<DataRecord>):Boolean=when(field.type){
    FieldType.NUMBER -> value.toDoubleOrNull()?.isFinite()==true
    FieldType.BOOLEAN -> value.lowercase() in setOf("true","false","0","1")
    FieldType.REFERENCE -> value.isBlank() || records.any{it.id==value && it.tableId==field.targetTableId}
    FieldType.DATE -> value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) && runCatching { java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.US).apply { isLenient=false }.parse(value) }.isSuccess
    FieldType.TEXT -> true
  }
  fun diagnostic(step:ActionStep,project:WorkshopProject):String? {
    val target=action(step.type).target
    return when {
      target==Target.TABLE && project.tables.none{it.id==step.targetId} -> "Choose an existing data type."
      target==Target.BEHAVIOR && project.rules.none{it.id==step.targetId && it.trigger==EventTrigger.ON_BEHAVIOR_CALL} -> "Choose a reusable behavior."
      target==Target.VARIABLE && step.targetId.isBlank() -> "Enter a variable name."
      target==Target.DRAWING && step.targetId !in setOf(DrawingOperations.STAGE,"@behaviorTarget") && project.objects.none{it.id==step.targetId && it.kind==ObjectKind.DRAWING_SURFACE} -> "Choose a drawing surface."
      target==Target.CANVAS && project.objects.none{it.id==step.targetId && it.kind==ObjectKind.AUTHORING_CANVAS} -> "Choose an editable canvas."
      target==Target.OBJECT && step.targetId !in setOf(AuthoringOperations.SELECTED,AuthoringOperations.LAST_CREATED,"@behaviorTarget") && project.objects.none{it.id==step.targetId} -> "Choose an existing object."
      step.type==ActionType.UPDATE_RECORD && project.tables.firstOrNull{it.id==step.targetId}?.fields?.none{it.name==step.propertyKey || it.id==step.propertyKey}!=false -> "Choose a field."
      else -> null
    }
  }
}
