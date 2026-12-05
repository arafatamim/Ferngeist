package com.tamimarafat.ferngeist.genui

import com.tamimarafat.ferngeist.genui.GenUiErrorCode.EXCESS_ARGS
import com.tamimarafat.ferngeist.genui.GenUiErrorCode.MISSING_REQUIRED
import com.tamimarafat.ferngeist.genui.GenUiErrorCode.NO_ROOT
import com.tamimarafat.ferngeist.genui.GenUiErrorCode.NULL_REQUIRED
import com.tamimarafat.ferngeist.genui.GenUiErrorCode.TYPE_MISMATCH
import com.tamimarafat.ferngeist.genui.GenUiErrorCode.UNKNOWN_COMPONENT
import com.tamimarafat.ferngeist.genui.GenUiErrorCode.UNKNOWN_FUNCTION

/**
 * Evaluates a parsed program to the tree a renderer draws (`spec/language.md` §2, §3, §8.4).
 *
 * Only what the `grammar`, `entry` and `streaming` fixtures exercise is implemented: entry
 * resolution, references, component materialisation, and the two builtins those cases use.
 * Actions, bindings, edit merge and query execution are deliberately absent rather than stubbed.
 */
internal class Evaluation(
    private val library: GenUiLibrary,
    private val program: List<Statement>,
    private val finished: Boolean,
) {
    private val errors = ArrayList<GenUiError>()
    private val unresolved = LinkedHashSet<String>()
    private val state = LinkedHashMap<String, GenUiValue>()
    private val values = LinkedHashMap<String, GenUiValue>()
    private val byName = LinkedHashMap<String, Statement>()
    private val inProgress = HashSet<String>()
    private var activeStatement: String? = null
    private val components =
        ComponentBuilder(library, ::eval) { code, hint -> errors += GenUiError(code, activeStatement, hint = hint) }

    fun evaluate(incomplete: Boolean): GenUiSnapshot {
        program.forEach { byName[it.name] = it }
        program.filterIsInstance<Statement.State>().forEach { state[it.name] = eval(it.expr) }

        val entry = entryName()
        if (entry == null) {
            if (finished) errors += GenUiError(NO_ROOT)
            return snapshot(null, emptyList(), incomplete)
        }

        val root = evalStatement(entry).asComponent()
        if (root == null && finished) errors += GenUiError(NO_ROOT)
        if (finished && root != null && entry != ROOT) errors += GenUiError(NO_ROOT, warning = true)
        return snapshot(root, ProgramGraph(program, byName).orphans(entry), incomplete)
    }

    /** `root` if the program names one, else the first value statement calling the library's root. */
    private fun entryName(): String? {
        if (ROOT in byName) return ROOT
        val rootComponent = library.rootComponent ?: return null
        return program
            .filterIsInstance<Statement.Value>()
            .firstOrNull { statement ->
                val call = statement.expr as? Expr.Call
                call != null && !call.builtin && call.name == rootComponent
            }?.name
    }

    private fun snapshot(
        root: GenUiValue.Component?,
        orphans: List<String>,
        incomplete: Boolean,
    ): GenUiSnapshot =
        GenUiSnapshot(
            root = root,
            errors = errors.toList(),
            unresolved = unresolved.toList(),
            orphans = orphans,
            incomplete = incomplete,
            state = state.toMap(),
        )

    private fun evalStatement(name: String): GenUiValue {
        values[name]?.let { return it }
        val statement = byName[name]
        if (statement == null) {
            unresolved += name
            return GenUiValue.Null
        }
        if (!inProgress.add(name)) {
            unresolved += name
            return GenUiValue.Null
        }
        val previous = activeStatement
        activeStatement = name
        val value =
            try {
                evaluate(statement)
            } finally {
                inProgress.remove(name)
                activeStatement = previous
            }
        values[name] = value
        return value
    }

    private fun evaluate(statement: Statement): GenUiValue =
        when (statement) {
            is Statement.Value -> eval(statement.expr)
            is Statement.State -> eval(statement.expr)
            is Statement.Query -> statement.defaults?.let(::eval) ?: GenUiValue.Null
            is Statement.Mutation -> GenUiValue.Null
        }

    private fun eval(expr: Expr): GenUiValue =
        when (expr) {
            is Expr.Lit -> expr.value
            is Expr.Ref -> resolve(expr.name)
            is Expr.ListLit -> GenUiValue.Arr(expr.items.mapNotNull(::evalElement))
            is Expr.ObjLit -> GenUiValue.Obj(expr.entries.associate { (key, value) -> key to eval(value) })
            is Expr.Call -> call(expr)
            is Expr.Binding -> eval(expr.value)
            else -> evalOperation(expr)
        }

    private fun evalOperation(expr: Expr): GenUiValue =
        when (expr) {
            is Expr.Unary ->
                when (expr.op) {
                    UnaryOp.NOT -> GenUiValue.Bool(!Values.truthy(eval(expr.operand)))
                    UnaryOp.NEGATE -> GenUiValue.Num(-Values.toNumber(eval(expr.operand)))
                }
            is Expr.Binary -> binary(expr)
            is Expr.Ternary ->
                if (Values.truthy(eval(expr.condition))) eval(expr.whenTrue) else eval(expr.whenFalse)
            is Expr.Member -> Values.member(eval(expr.target), expr.field)
            is Expr.Index -> Values.index(eval(expr.target), eval(expr.index))
            else -> GenUiValue.Null
        }

    private fun binary(expr: Expr.Binary): GenUiValue =
        when (expr.op) {
            BinaryOp.AND -> {
                val left = eval(expr.left)
                if (Values.truthy(left)) eval(expr.right) else left
            }
            BinaryOp.OR -> {
                val left = eval(expr.left)
                if (Values.truthy(left)) left else eval(expr.right)
            }
            else -> Values.binary(expr.op, eval(expr.left), eval(expr.right))
        }

    private fun resolve(name: String): GenUiValue {
        if (name.startsWith("$")) {
            return state.getOrPut(name) { GenUiValue.Null }
        }
        return evalStatement(name)
    }

    /** An unresolved reference is left out of an array rather than rendered as a hole (§2.3, §4.5). */
    private fun evalElement(expr: Expr): GenUiValue? {
        if (expr is Expr.Ref) {
            val missing =
                !expr.name.startsWith("$") && (expr.name !in byName || expr.name in inProgress)
            if (missing) {
                unresolved += expr.name
                return null
            }
        }
        return eval(expr)
    }

    private fun call(call: Expr.Call): GenUiValue = if (call.builtin) builtin(call) else components.build(call)

    private fun builtin(call: Expr.Call): GenUiValue {
        val arguments = call.args.map(::eval)
        return when (call.name) {
            "Count" -> Builtins.count(arguments.getOrNull(0) ?: GenUiValue.Null)
            "Filter" ->
                Builtins.filter(
                    array = arguments.getOrNull(0) ?: GenUiValue.Null,
                    field = (arguments.getOrNull(1) as? GenUiValue.Str)?.value.orEmpty(),
                    op = (arguments.getOrNull(2) as? GenUiValue.Str)?.value ?: "==",
                    expected = arguments.getOrNull(FILTER_VALUE_ARG) ?: GenUiValue.Null,
                )
            else -> {
                errors +=
                    GenUiError(
                        UNKNOWN_FUNCTION,
                        activeStatement,
                        hint = "functions: " + library.functionNames.joinToString(", "),
                    )
                GenUiValue.Null
            }
        }
    }

    private companion object {
        const val ROOT = "root"

        /** `@Filter(array, field, op, value)`: the compared value is the fourth argument. */
        const val FILTER_VALUE_ARG = 3
    }
}

/** Which value statements a program's entry reaches, following references (§2.3). */
private class ProgramGraph(
    private val program: List<Statement>,
    private val byName: Map<String, Statement>,
) {
    /**
     * Value statements the entry cannot reach. A program with no entry has no orphans, and with no
     * reachable tree every other value statement is one (§2.3).
     */
    fun orphans(entry: String): List<String> {
        val reachable = reachableFrom(entry)
        return program
            .filterIsInstance<Statement.Value>()
            .map { it.name }
            .distinct()
            .filter { it != entry && it !in reachable }
    }

    private fun reachableFrom(entry: String): Set<String> {
        val reachable = LinkedHashSet<String>()
        val pending = ArrayDeque(listOf(entry))
        while (pending.isNotEmpty()) {
            val name = pending.removeFirst()
            if (reachable.add(name)) {
                byName[name]?.let { pending.addAll(referencesOf(it)) }
            }
        }
        return reachable
    }

    private fun referencesOf(statement: Statement): List<String> =
        when (statement) {
            is Statement.Value -> referencesOf(statement.expr)
            is Statement.State -> referencesOf(statement.expr)
            is Statement.Query -> statement.defaults?.let(::referencesOf).orEmpty()
            is Statement.Mutation -> emptyList()
        }

    private fun referencesOf(expr: Expr): List<String> {
        val names = ArrayList<String>()
        val pending = ArrayDeque(listOf(expr))
        while (pending.isNotEmpty()) {
            when (val current = pending.removeFirst()) {
                is Expr.Ref -> if (!current.name.startsWith("$")) names += current.name
                is Expr.ListLit -> pending.addAll(current.items)
                is Expr.ObjLit -> pending.addAll(current.entries.map { it.second })
                is Expr.Unary -> pending += current.operand
                is Expr.Binary -> {
                    pending += current.left
                    pending += current.right
                }
                is Expr.Ternary -> {
                    pending += current.condition
                    pending += current.whenTrue
                    pending += current.whenFalse
                }
                is Expr.Member -> pending += current.target
                is Expr.Index -> {
                    pending += current.target
                    pending += current.index
                }
                is Expr.Call -> pending.addAll(current.args)
                is Expr.Binding -> pending += current.value
                is Expr.Lit -> Unit
            }
        }
        return names
    }
}

/**
 * Materialises component calls against the catalogue (§8.2, §8.4). [report] attributes an error to
 * whichever statement the evaluator is in; [eval] evaluates an argument in that same evaluation.
 */
private class ComponentBuilder(
    private val library: GenUiLibrary,
    private val eval: (Expr) -> GenUiValue,
    private val report: (GenUiErrorCode, String) -> Unit,
) {
    fun build(call: Expr.Call): GenUiValue {
        val component =
            library.components[call.name]
                ?: run {
                    report(UNKNOWN_COMPONENT, library.componentHint())
                    return GenUiValue.Null
                }
        if (call.args.size > component.props.size) {
            report(EXCESS_ARGS, component.signature())
        }
        val props = materialise(component, call.args)
        return props?.let { GenUiValue.Component(call.name, it) } ?: GenUiValue.Null
    }

    /** Returns the props, or null when a required one could not be filled (§8.2, §8.4). */
    private fun materialise(
        component: GenUiComponent,
        args: List<Expr>,
    ): Map<String, GenUiValue>? {
        val props = LinkedHashMap<String, GenUiValue>()
        for ((position, prop) in component.props.withIndex()) {
            if (!fill(component, prop, args.getOrNull(position), props)) return null
        }
        return props
    }

    /** Fills one prop; false means the component is dropped because a required one is missing. */
    private fun fill(
        component: GenUiComponent,
        prop: GenUiProp,
        argument: Expr?,
        props: MutableMap<String, GenUiValue>,
    ): Boolean {
        if (argument == null) return fillMissing(component, prop, props)
        val value = eval(argument)
        if (value is GenUiValue.Null && prop.required) {
            report(NULL_REQUIRED, component.signature())
            return fillMissing(component, prop, props)
        }
        val checked = validate(component, prop, value)
        if (checked == null) return !prop.required
        props[prop.name] = checked
        return true
    }

    /** A missing required prop takes the schema default, or drops the component. */
    private fun fillMissing(
        component: GenUiComponent,
        prop: GenUiProp,
        props: MutableMap<String, GenUiValue>,
    ): Boolean {
        val default = prop.default
        if (default != null) {
            props[prop.name] = default
            return true
        }
        if (!prop.required) return true
        report(MISSING_REQUIRED, component.signature())
        return false
    }

    private fun validate(
        component: GenUiComponent,
        prop: GenUiProp,
        value: GenUiValue,
    ): GenUiValue? {
        val allowed = prop.allowedValues
        if (allowed != null && (value !is GenUiValue.Str || value.value !in allowed)) {
            report(TYPE_MISMATCH, component.signature())
            return null
        }
        return when (val kind = prop.kind) {
            GenUiPropKind.Any, GenUiPropKind.ActionSlot -> value
            is GenUiPropKind.Collection ->
                if (value is GenUiValue.Arr) {
                    GenUiValue.Arr(value.items.mapNotNull { element -> validate(component, kind.element, element) })
                } else {
                    mismatch(component)
                }
            else -> if (matches(kind, value)) value else mismatch(component)
        }
    }

    private fun validate(
        component: GenUiComponent,
        kind: GenUiPropKind?,
        value: GenUiValue,
    ): GenUiValue? =
        when {
            kind == null || kind == GenUiPropKind.Any || kind == GenUiPropKind.ActionSlot -> value
            // A component that was already dropped for its own reason must not be reported twice,
            // and an explicit null renders nothing anyway, so both leave the array silently.
            value is GenUiValue.Null -> null
            matches(kind, value) -> value
            else -> mismatch(component)
        }

    private fun matches(
        kind: GenUiPropKind,
        value: GenUiValue,
    ): Boolean =
        when (kind) {
            GenUiPropKind.Text -> value is GenUiValue.Str
            GenUiPropKind.Number -> value is GenUiValue.Num
            GenUiPropKind.Boolean -> value is GenUiValue.Bool
            GenUiPropKind.Map -> value is GenUiValue.Obj
            is GenUiPropKind.Collection -> value is GenUiValue.Arr
            GenUiPropKind.ComponentSlot -> value is GenUiValue.Component
            GenUiPropKind.ActionSlot, GenUiPropKind.Any -> true
        }

    private fun mismatch(component: GenUiComponent): GenUiValue? {
        report(TYPE_MISMATCH, component.signature())
        return null
    }
}

private fun GenUiComponent.signature(): String =
    name + "(" + props.joinToString(", ") { prop -> if (prop.required) "${prop.name}*" else prop.name } + ")"

private fun GenUiLibrary.componentHint(): String = "components: " + components.keys.joinToString(", ")
