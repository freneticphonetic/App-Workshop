package com.example.engine

import kotlin.math.abs

data class RuntimeMessage(
  val id: String = newId("msg"),
  val text: String,
  val timestamp: Long = System.currentTimeMillis(),
)

data class TraceEntry(
  val id: String = newId("trc"),
  val summary: String,
  val timestamp: Long = System.currentTimeMillis(),
)

data class RuntimeState(
  val objects: List<WorkshopObject>,
  val tables: List<DataTypeSchema>,
  val records: List<DataRecord>,
  val variables: Map<String, String>,
  val messages: List<RuntimeMessage> = emptyList(),
  val traces: List<TraceEntry> = emptyList(),
  val activeCollisions: Set<String> = emptySet(),
  val soundQueue: List<Pair<Double, Int>> = emptyList(),
  val authoring: AuthoringState = AuthoringState(),
  val drawings: Map<String, DrawingDocument> = emptyMap(),
  val savedDrawings: Map<String, String> = emptyMap(),
  val drawingRevision: Long = 0,
  val touch: Map<String, String> = emptyMap(),
  val sessionValues: Map<String, Map<String,String>> = emptyMap(),
  val sessionKey: String? = null,
  val touchSnapshots: Map<String, DrawingDocument> = emptyMap(),
  val behaviorRules: List<WorkshopRule> = emptyList(),
  val callFrame: Map<String,String> = emptyMap(),
  val variableDefinitions: List<WorkshopVariable> = emptyList(),
) {
  fun toEvalContext(): ExpressionEvaluator.EvalContext =
    ExpressionEvaluator.EvalContext(
      objects = objects,
      tables = tables,
      records = records,
      variables = variables + sessionKey?.let{sessionValues[it]}.orEmpty() + touch + callFrame,
    )

  companion object {
    fun fromProject(project: WorkshopProject): RuntimeState =
      RuntimeState(
        objects = project.objects,
        drawings = DrawingOperations.load(project),
        tables = project.tables,
        records = project.records,
        variables = project.variables.associate { it.name to (if(it.persistent) it.storedValue ?: it.initialValue else it.initialValue) },
        variableDefinitions=project.variables,
        behaviorRules = project.rules.filter { it.trigger==EventTrigger.ON_BEHAVIOR_CALL },
      )
  }
}

/**
 * Deterministic interpreter for Workshop's unified Object-Property-Event-Action-Relationship
 * model. Handles UI events, expressions, loops, database mutations, physics ticks, and collisions.
 */
object WorkshopRuntime {

  private const val MAX_REPEAT_ITERATIONS = 50
  private class Budget(var remaining: Int = 1000, var exhausted: Boolean = false)

  fun startProject(project: WorkshopProject): RuntimeState {
    val initial = RuntimeState.fromProject(project)
    return dispatchEvent(initial, project.rules, EventTrigger.ON_SCREEN_LOAD)
  }

  fun onObjectTapped(state: RuntimeState, rules: List<WorkshopRule>, objectId: String): RuntimeState {
    return dispatchEvent(state, rules, EventTrigger.ON_TAP, sourceObjectId = objectId)
  }

  fun onTouch(state: RuntimeState, rules: List<WorkshopRule>, id: String, trigger: EventTrigger, x: Float, y: Float): RuntimeState =
    onTouch(state,rules,id,trigger,TouchPayload(x,y))

  fun onTouch(state: RuntimeState, rules: List<WorkshopRule>, id: String, trigger: EventTrigger, payload: TouchPayload): RuntimeState {
    if (!trigger.isTouchEvent || !payload.x.isFinite() || !payload.y.isFinite() ||
        (id!=DrawingOperations.STAGE && state.objects.none { it.id==id && it.kind==ObjectKind.DRAWING_SURFACE })) return state
    var current=state
    if(trigger==EventTrigger.ON_TOUCH_START) {
      current=current.copy(touchSnapshots=current.touchSnapshots+(id to (current.drawings[id] ?: DrawingDocument())),
        sessionValues=current.sessionValues.filterKeys{!it.startsWith("$id:")})
    }
    if(trigger==EventTrigger.ON_TOUCH_CANCEL) {
      current.touchSnapshots[id]?.let { current=current.copy(drawings=current.drawings+(id to it.end())) }
    }
    current=dispatchEvent(current.copy(touch=payload.variables(id,trigger)),rules,trigger,id,logTrace=trigger!=EventTrigger.ON_TOUCH_MOVE && trigger!=EventTrigger.ON_GESTURE_TRANSFORM)
    if(trigger==EventTrigger.ON_TOUCH_CANCEL || trigger==EventTrigger.ON_TOUCH_END) {
      current=current.copy(touchSnapshots=current.touchSnapshots-id)
    }
    return current.copy(touch=emptyMap(),sessionKey=null)
  }

  fun onObjectValueChanged(
    state: RuntimeState,
    rules: List<WorkshopRule>,
    objectId: String,
    newValue: PropertyValue,
  ): RuntimeState {
    val updatedObjects =
      state.objects.map { obj ->
        if (obj.id == objectId) {
          obj.copy(properties = obj.properties + ("value" to newValue))
        } else obj
      }
    val nextState = state.copy(objects = updatedObjects)
    return dispatchEvent(nextState, rules, EventTrigger.ON_VALUE_CHANGE, sourceObjectId = objectId)
  }

  fun onObjectDraggedBy(state: RuntimeState, objectId: String, dx: Float, dy: Float): RuntimeState {
    val obj = state.objects.firstOrNull { it.id == objectId } ?: return state
    if (AuthoringOperations.isCanvasChild(state.objects,obj)) return AuthoringOperations.mutate(state, AuthoringOperations.update(state.objects,AuthoringOperations.move(obj,dx,dy)))
    return onObjectDragged(state, objectId, obj.x + dx, obj.y + dy)
  }

  fun onObjectDragged(
    state: RuntimeState,
    objectId: String,
    newX: Float,
    newY: Float,
  ): RuntimeState {
    val updatedObjects =
      state.objects.map { obj ->
        if (obj.id == objectId) {
          obj.copy(
            x = newX.coerceIn(0.01f, (1f - obj.widthFraction).coerceAtLeast(0.05f)),
            y = newY.coerceIn(0.01f, 0.88f),
          )
        } else obj
      }
    return state.copy(objects = updatedObjects)
  }

  fun stepFrame(
    state: RuntimeState,
    rules: List<WorkshopRule>,
    dtSeconds: Float,
    stageHeightDp: Float = 480f,
  ): RuntimeState {
    // 1. Advance objects that have velocity (vx, vy) and bounce off stage bounds
    val movedObjects =
      state.objects.map { obj ->
        if(obj.parentId != null) return@map obj
        val vx = obj.properties["vx"]?.asDouble() ?: 0.0
        val vy = obj.properties["vy"]?.asDouble() ?: 0.0
        if (abs(vx) < 1e-5 && abs(vy) < 1e-5) {
          obj
        } else {
          var nextVx = vx
          var nextVy = vy
          var nextX = obj.x + (vx * dtSeconds).toFloat()
          var nextY = obj.y + (vy * dtSeconds).toFloat()
          val maxX = (1f - obj.widthFraction).coerceAtLeast(0.05f)
          val heightFraction = (obj.heightDp / stageHeightDp).coerceIn(0.06f, 0.4f)
          val maxY = (1f - heightFraction).coerceAtLeast(0.1f)

          if (nextX <= 0f) {
            nextX = 0f
            nextVx = abs(vx)
          } else if (nextX >= maxX) {
            nextX = maxX
            nextVx = -abs(vx)
          }
          if (nextY <= 0f) {
            nextY = 0f
            nextVy = abs(vy)
          } else if (nextY >= maxY) {
            nextY = maxY
            nextVy = -abs(vy)
          }
          obj.copy(
            x = nextX,
            y = nextY,
            properties =
              obj.properties +
                ("vx" to PropertyValue.NumberVal(nextVx)) +
                ("vy" to PropertyValue.NumberVal(nextVy)),
          )
        }
      }

    var current = state.copy(objects = movedObjects, soundQueue = emptyList())

    // 2. Run ON_TICK rules
    current = dispatchEvent(current, rules, EventTrigger.ON_TICK, logTrace = false)

    // 3. Detect AABB collisions and trigger ON_COLLISION on rising edge
    val collisionRules = rules.filter { it.enabled && it.trigger == EventTrigger.ON_COLLISION }
    val newActiveCollisions = mutableSetOf<String>()
    val budget = Budget()
    for (rule in collisionRules) {
      val a = current.objects.firstOrNull { it.id == rule.sourceObjectId } ?: continue
      val b = current.objects.firstOrNull { it.id == rule.secondaryObjectId } ?: continue
      if (isOverlapping(a, b, stageHeightDp)) {
        val pairKey = "${rule.id}:${a.id}:${b.id}"
        newActiveCollisions += pairKey
        if (pairKey !in current.activeCollisions) {
          val condOk =
            rule.condition == null ||
              ExpressionEvaluator.evaluateCondition(rule.condition, current.toEvalContext())
          if (condOk) {
            current =
              executeActions(
                current,
                rule.actions,
                traceHeader = "Collision: ${a.name} touched ${b.name}",
                budget = budget,
              )
          }
        }
      }
    }
    return current.copy(activeCollisions = newActiveCollisions)
  }

  private fun isOverlapping(a: WorkshopObject, b: WorkshopObject, stageHeightDp: Float): Boolean {
    val aH = (a.heightDp / stageHeightDp).coerceIn(0.05f, 0.5f)
    val bH = (b.heightDp / stageHeightDp).coerceIn(0.05f, 0.5f)
    val overlapX = a.x < b.x + b.widthFraction && a.x + a.widthFraction > b.x
    val overlapY = a.y < b.y + bH && a.y + aH > b.y
    return overlapX && overlapY
  }

  fun dispatchEvent(
    state: RuntimeState,
    rules: List<WorkshopRule>,
    trigger: EventTrigger,
    sourceObjectId: String = "",
    logTrace: Boolean = true,
  ): RuntimeState {
    if(trigger==EventTrigger.ON_BEHAVIOR_CALL) return state
    var current = state
    val matching =
      rules.filter { rule ->
        rule.enabled &&
          rule.trigger == trigger &&
          (trigger == EventTrigger.ON_SCREEN_LOAD ||
            trigger == EventTrigger.ON_TICK ||
            rule.sourceObjectId == sourceObjectId)
      }
    val budget = Budget()
    for (rule in matching) {
      current=current.copy(sessionKey=if(trigger.isTouchEvent) "$sourceObjectId:${rule.behaviorName.ifBlank { "_default" }}" else null)
      val condOk =
        rule.condition == null ||
          ExpressionEvaluator.evaluateCondition(rule.condition, current.toEvalContext())
      if(logTrace && trigger.isTouchEvent) current=appendTrace(current,"${trigger.name}: ${current.touch.entries.joinToString { "${it.key}=${it.value}" }}; condition=$condOk")
      if (condOk) {
        val srcName =
          current.objects.firstOrNull { it.id == rule.sourceObjectId }?.name ?: trigger.phrase
        val header = if (logTrace) "When $srcName ${trigger.phrase}" else null
        current = executeActions(current, rule.actions, traceHeader = header, budget = budget)
      }
    }
    return current.copy(sessionKey=null)
  }

  private fun executeActions(
    initialState: RuntimeState,
    actions: List<ActionStep>,
    traceHeader: String?,
    budget: Budget,
  ): RuntimeState {
    var current = initialState
    if (traceHeader != null && actions.isNotEmpty()) {
      current = appendTrace(current, traceHeader)
    }
    for (step in actions) {
      if(traceHeader!=null) current=appendTrace(current,"${step.type.label}: ${step.targetId} ${step.propertyKey}")
      current = executeSingleStep(current, step, budget, 0)
      if (budget.exhausted) break
    }
    return current
  }

  private fun executeSingleStep(state: RuntimeState, step: ActionStep, budget: Budget, depth: Int): RuntimeState {
    if (budget.remaining-- <= 0 || depth > 16) {
      if (budget.exhausted) return state
      budget.exhausted = true
      return appendTrace(state.copy(messages = (state.messages + RuntimeMessage(text = "Execution limit reached")).takeLast(4)), "Execution budget exceeded")
    }
    val ctx = state.toEvalContext()
    val resolvedTarget = AuthoringOperations.resolve(state, step.targetId)
    return when (step.type) {
      ActionType.CALL_BEHAVIOR -> {
        val rule=state.behaviorRules.firstOrNull { it.id==step.targetId && it.enabled }
          ?: return appendTrace(state,"Missing or disabled behavior ${step.targetId}")
        val target=if(step.secondaryExpr=="@behaviorTarget") state.callFrame["behaviorTarget"].orEmpty() else step.secondaryExpr
        if(target.isNotBlank() && target!=DrawingOperations.STAGE && state.objects.none{it.id==target})
          return appendTrace(state,"Invalid behavior target: $target")
        val input=ExpressionEvaluator.evaluateString(step.expression,ctx)
        if(!CapabilityRegistry.validVariableValue(rule.behaviorInputType,input)) return appendTrace(state,"Invalid ${rule.behaviorInputType} behavior input")
        val frame=mapOf("behaviorInput" to input,"behaviorTarget" to target)
        var acc=state.copy(callFrame=frame)
        if(rule.condition==null || ExpressionEvaluator.evaluateCondition(rule.condition,acc.toEvalContext())) {
          acc=appendTrace(acc,"Call behavior ${rule.behaviorName.ifBlank { rule.id }}")
          for(child in rule.actions) {
            acc=executeSingleStep(acc,child,budget,depth+1)
            if(budget.exhausted) break
          }
        }
        acc.copy(callFrame=state.callFrame)
      }
      ActionType.UPDATE_RECORD, ActionType.DELETE_RECORD -> {
        val table=state.tables.firstOrNull { it.id==step.targetId } ?: return appendTrace(state,"Missing data type")
        val id=ExpressionEvaluator.evaluateString(step.expression,ctx)
        val rec=state.records.firstOrNull { it.id==id && it.tableId==table.id } ?: return appendTrace(state,"No selected record in ${table.name}")
        if(step.type==ActionType.DELETE_RECORD) appendTrace(state.copy(records=state.records.filterNot{it.id==rec.id}),"Deleted record $id")
        else {
          val field=table.fields.firstOrNull{it.name==step.propertyKey || it.id==step.propertyKey} ?: return appendTrace(state,"Unknown field ${step.propertyKey}")
          val value=ExpressionEvaluator.evaluateString(step.secondaryExpr,ctx)
          if(!CapabilityRegistry.validFieldValue(field,value,state.records)) return appendTrace(state,"Invalid ${field.type.label} value for ${field.name}")
          appendTrace(state.copy(records=state.records.map{if(it.id==id) it.copy(values=it.values+(field.name to value)) else it}),"Updated ${table.name}.${field.name}")
        }
      }
      ActionType.FOR_EACH_RECORD -> {
        if(state.tables.none{it.id==step.targetId}) return appendTrace(state,"Missing data type")
        val rows=state.records.filter{it.tableId==step.targetId}
        var acc=state
        if(rows.size>MAX_REPEAT_ITERATIONS) acc=appendTrace(acc,"For each limited to $MAX_REPEAT_ITERATIONS records")
        for(rec in rows.take(MAX_REPEAT_ITERATIONS)) {
          acc=acc.copy(callFrame=state.callFrame+("recordId" to rec.id))
          for(child in step.nestedSteps) {
            acc=executeSingleStep(acc,child,budget,depth+1)
            if(budget.exhausted) break
          }
          if(budget.exhausted) break
        }
        acc.copy(callFrame=state.callFrame)
      }
      ActionType.CREATE_RECORD -> {
        val table = state.tables.firstOrNull { it.id == step.targetId } ?: return state
        val evaluatedValues =
          step.fieldMappings.mapValues { (_, expr) ->
            ExpressionEvaluator.evaluateString(expr, ctx)
          }
        val newRecord = DataRecord(tableId = table.id, values = evaluatedValues)
        val summary = "Created ${table.name} record"
        appendTrace(state.copy(records = listOf(newRecord) + state.records), summary)
      }
      ActionType.SET_PROPERTY -> {
        val evalStr = ExpressionEvaluator.evaluateString(step.expression, ctx)
        val updated =
          state.objects.map { obj ->
            if (obj.id != resolvedTarget) obj
            else {
              val existing = obj.properties[step.propertyKey]
              val newVal =
                when (existing) {
                  is PropertyValue.NumberVal ->
                    PropertyValue.NumberVal(evalStr.toDoubleOrNull() ?: existing.value)
                  is PropertyValue.BoolVal ->
                    PropertyValue.BoolVal(evalStr.equals("true", true) || evalStr == "1")
                  is PropertyValue.ColorVal -> PropertyValue.ColorVal(evalStr)
                  else -> PropertyValue.TextVal(evalStr)
                }
              obj.copy(properties = obj.properties + (step.propertyKey to newVal))
            }
          }
        if (state.objects.any{it.id==resolvedTarget && AuthoringOperations.isCanvasChild(state.objects,it)}) AuthoringOperations.mutate(state,updated) else state.copy(objects = updated)
      }
      ActionType.INCREMENT_PROPERTY -> {
        val delta = ExpressionEvaluator.evaluateNumber(step.expression, ctx, fallback = 1.0)
        val updated =
          state.objects.map { obj ->
            if (obj.id != resolvedTarget) obj
            else {
              val cur = obj.properties[step.propertyKey]?.asDouble() ?: 0.0
              obj.copy(
                properties =
                  obj.properties + (step.propertyKey to PropertyValue.NumberVal(cur + delta))
              )
            }
          }
        if (state.objects.any{it.id==resolvedTarget && AuthoringOperations.isCanvasChild(state.objects,it)}) AuthoringOperations.mutate(state,updated) else state.copy(objects = updated)
      }
      ActionType.SET_VARIABLE -> {
        val evalStr = ExpressionEvaluator.evaluateString(step.expression, ctx)
        val def=state.variableDefinitions.firstOrNull{it.name==step.targetId}
        if(def!=null && !CapabilityRegistry.validVariableValue(def.valueType,evalStr)) appendTrace(state,"Invalid ${def.valueType} value for ${def.name}")
        else state.copy(variables = state.variables + (step.targetId to evalStr))
      }
      ActionType.SET_LOCAL_VALUE -> {
        if(state.callFrame.isEmpty() || step.targetId in setOf("behaviorInput","behaviorTarget","recordId") || step.targetId.isBlank()) return appendTrace(state,"Local values require a call or collection scope; reserved names are read-only")
        state.copy(callFrame=state.callFrame+(step.targetId to ExpressionEvaluator.evaluateString(step.expression,ctx)))
      }
      ActionType.SET_SESSION_VALUE -> {
        val key=state.sessionKey ?: return appendTrace(state,"Session values require a touch event")
        val value=ExpressionEvaluator.evaluateString(step.expression,ctx)
        appendTrace(state.copy(sessionValues=state.sessionValues+(key to (state.sessionValues[key].orEmpty()+(step.targetId to value)))),"Session ${step.targetId} = $value")
      }
      ActionType.SHOW_MESSAGE -> {
        val text = ExpressionEvaluator.evaluateString(step.expression, ctx)
        val msg = RuntimeMessage(text = text)
        appendTrace(
          state.copy(messages = (state.messages + msg).takeLast(4)),
          "Display \"$text\"",
        )
      }
      ActionType.MOVE_OBJECT -> {
        val dx = ExpressionEvaluator.evaluateNumber(step.expression, ctx, 0.0).toFloat()
        val dy = ExpressionEvaluator.evaluateNumber(step.secondaryExpr, ctx, 0.0).toFloat()
        val updated =
          state.objects.map { obj ->
            if (obj.id != resolvedTarget) obj
            else {
              val maxX = (1f - obj.widthFraction).coerceAtLeast(0.05f)
              obj.copy(
                x = (obj.x + dx).coerceIn(0.01f, maxX),
                y = (obj.y + dy).coerceIn(0.01f, 0.88f),
              )
            }
          }
        if (state.objects.any{it.id==resolvedTarget && AuthoringOperations.isCanvasChild(state.objects,it)}) AuthoringOperations.mutate(state,updated) else state.copy(objects = updated)
      }
      ActionType.CLEAR_INPUT -> {
        val updated =
          state.objects.map { obj ->
            if (obj.id != resolvedTarget) obj
            else obj.copy(properties = obj.properties + ("value" to PropertyValue.TextVal("")))
          }
        if (state.objects.any{it.id==resolvedTarget && AuthoringOperations.isCanvasChild(state.objects,it)}) AuthoringOperations.mutate(state,updated) else state.copy(objects = updated)
      }
      ActionType.PLAY_TONE -> {
        val freq = ExpressionEvaluator.evaluateNumber(step.expression, ctx, 587.33)
        val dur = ExpressionEvaluator.evaluateNumber(step.secondaryExpr, ctx, 120.0).toInt()
        state.copy(soundQueue = state.soundQueue + (freq to dur))
      }
      ActionType.CREATE_OBJECT -> {
        val kind = runCatching { ObjectKind.valueOf(step.propertyKey) }.getOrNull()
        val made = runCatching { AuthoringOperations.create(state.objects, requireNotNull(kind), requireNotNull(resolvedTarget), ExpressionEvaluator.evaluateString(step.expression,ctx)) }
        if (made.isFailure) appendTrace(state.copy(messages=(state.messages+RuntimeMessage(text=made.exceptionOrNull()?.message ?: "Cannot create object")).takeLast(4)), "Create object failed")
        else {
          val obj=made.getOrThrow();val changed=AuthoringOperations.mutate(state,state.objects+obj)
          appendTrace(changed.copy(authoring=changed.authoring.copy(lastCreatedId=obj.id)), "Created ${obj.name}")
        }
      }
      ActionType.SELECT_OBJECT -> AuthoringOperations.select(state,step.targetId)
      ActionType.OPEN_INSPECTOR -> AuthoringOperations.inspect(state,step.targetId)
      ActionType.SAVE_DEFINITION -> appendTrace(state.copy(authoring=state.authoring.copy(savedChildren=AuthoringOperations.children(state.objects),saveRevision=state.authoring.saveRevision+1)), "Saved authored objects")
      ActionType.UNDO_AUTHORING -> AuthoringOperations.undo(state)
      ActionType.DELETE_OBJECT -> {
        if(state.objects.any{it.id==resolvedTarget && AuthoringOperations.isCanvasChild(state.objects,it)})
          AuthoringOperations.mutate(state,AuthoringOperations.delete(state.objects,resolvedTarget!!)) else state
      }
      ActionType.BEGIN_PATH, ActionType.APPEND_POINT, ActionType.END_PATH, ActionType.CLEAR_DRAWING, ActionType.UNDO_DRAWING, ActionType.REDO_DRAWING, ActionType.CANCEL_PATH, ActionType.SAVE_DRAWING -> {
        val surface=state.objects.firstOrNull { it.id==resolvedTarget && it.kind==ObjectKind.DRAWING_SURFACE }
        val surfaceId=if(resolvedTarget==DrawingOperations.STAGE) DrawingOperations.STAGE else surface?.id ?: return state
        val doc=state.drawings[surfaceId] ?: DrawingDocument()
        val x=ExpressionEvaluator.evaluateNumber(step.expression.ifBlank { "touchX" },ctx,Double.NaN)
        val y=ExpressionEvaluator.evaluateNumber(step.secondaryExpr.ifBlank { "touchY" },ctx,Double.NaN)
        val point=if(x.isFinite() && y.isFinite()) DrawingPoint(x.coerceIn(0.0,1.0),y.coerceIn(0.0,1.0)) else null
        if(step.type==ActionType.SAVE_DRAWING) return state.copy(savedDrawings=state.savedDrawings+(surfaceId to doc.encode()),drawingRevision=state.drawingRevision+1)
        val next=when(step.type) {
          ActionType.BEGIN_PATH -> if(point!=null) doc.begin(point,step.fieldMappings["color"]?.takeIf{it.isNotBlank()}?.let{ExpressionEvaluator.evaluateString(it,ctx)} ?: surface?.properties?.get("brushColor")?.asString() ?: "violet",step.fieldMappings["width"]?.takeIf{it.isNotBlank()}?.let{ExpressionEvaluator.evaluateNumber(it,ctx,4.0)} ?: surface?.properties?.get("strokeWidth")?.asDouble() ?: 4.0) else doc
          ActionType.APPEND_POINT -> if(point!=null) doc.append(point) else doc
          ActionType.END_PATH -> doc.end()
          ActionType.CLEAR_DRAWING -> DrawingDocument()
          ActionType.UNDO_DRAWING -> doc.undo()
          ActionType.REDO_DRAWING -> doc.redo()
          ActionType.CANCEL_PATH -> doc.cancel()
          else -> doc
        }
        state.copy(drawings=state.drawings+(surfaceId to next))
      }
      ActionType.IF_ELSE -> {
        val op=runCatching{ConditionOp.valueOf(step.propertyKey)}.getOrDefault(ConditionOp.EQUALS)
        val condition=ExpressionEvaluator.evaluateCondition(RuleCondition(step.expression,op,step.secondaryExpr),ctx)
        val branch=if(condition) step.nestedSteps else step.elseSteps
        var acc=appendTrace(state,"If ${step.expression} ${op.symbol} ${step.secondaryExpr}: $condition")
        for(child in branch) { acc=executeSingleStep(acc,child,budget,depth+1); if(budget.exhausted) break }
        acc
      }
      ActionType.REPEAT -> {
        val count =
          ExpressionEvaluator.evaluateNumber(step.repeatCountExpr, ctx, 1.0)
            .toInt()
            .coerceIn(0, MAX_REPEAT_ITERATIONS)
        var acc = state
        repeat(count) {
          for (child in step.nestedSteps) {
            acc = executeSingleStep(acc, child, budget, depth + 1)
            if (budget.exhausted) return acc
          }
        }
        acc
      }
    }
  }

  private fun appendTrace(state: RuntimeState, summary: String): RuntimeState {
    val updated = (listOf(TraceEntry(summary = summary)) + state.traces).take(250)
    return state.copy(traces = updated)
  }
}
