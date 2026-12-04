package dev.androidpoet.kmpcli.cli

/**
 * What an agent is given, after [KMP_RULES] where both apply, when its thread works in a project
 * that uses Compose: every check of the Compose Rules linters, by the names the linters report.
 * Generated from the rule tables of the compose-rules skill; keep the two in step.
 */
val COMPOSE_RULES = """
# Writing Compose code

Every @Composable you write or change follows these 43 rules. Each one starts with its ktlint id
(`compose:<id>`) and its detekt name, which is how the linters report it; a rule with one name is
detekt-only. The project's own lint configuration wins: read `.editorconfig` and `detekt.yml` for
rules it turned off before you apply one. When the project runs these linters, run them after
editing and treat their output as final.

Source: Compose Rules by Nacho Lopez (mrmans0n.github.io/compose-rules, v0.6.8, Apache-2.0),
restated.

## State

- `vm-forwarding-check` / `ViewModelForwarding`: Hoist state. Do not pass a ViewModel or a DI
  object down to child composables; pass the data they need and lambdas for events.
- `remember-missing-check` / `RememberMissing`: Wrap every `mutableStateOf` and other `State`
  builder in `remember` when it is created inside a composable.
- `VarsWithoutStateBacking`: Do not use a plain local `var` for UI state in a composable. Back it
  with `remember { mutableStateOf(...) }`.
- `mutable-state-autoboxing` / `MutableStateAutoboxing`: Use the primitive variants:
  `mutableIntStateOf`, `mutableLongStateOf`, `mutableFloatStateOf`, `mutableDoubleStateOf`, and
  `mutableIntListOf` / `mutableIntSetOf` / `mutableIntIntMapOf` and their Long and Float siblings.

## Composables

### Parameters

- `mutable-params-check` / `MutableParams`: Do not accept inherently mutable types (`ArrayList`,
  `MutableList`, `ViewModel`, ...) as parameters. Model mutations as event lambdas.
- `mutable-state-param-check` / `MutableStateParam`: Do not accept `MutableState<T>` as a
  parameter. Take the value plus an `onXChange` lambda, or a dedicated state holder class.
- `state-param-check` / `StateParam`: Do not accept `State<T>` as a parameter. Pass the value.
- `param-order-check` / `ComposableParamOrder`: Order parameters: required, then `modifier`, then
  other optional, then an optional trailing lambda.
- `parameter-naming` / `ParameterNaming`: Name event lambdas `on` + present-tense verb: `onClick`,
  `onChange`, never `onClicked` or `onChanged`.
- `content-trailing-lambda` / `ContentTrailingLambda`: Put the main content slot (`content:
  @Composable () -> Unit`) last so it is the trailing lambda.
- `lambda-param-event-trailing` / `LambdaParameterEventTrailing`: Do not leave an event lambda in
  the trailing position. Put required event lambdas before `modifier`.

### Emitting content

- `content-emitter-returning-values-check` / `ContentEmitterReturningValues`: A composable either
  emits UI or returns a value, never both.
- `multiple-emitters-check` / `MultipleEmitters`: Emit zero or one root layout node. Wrap siblings
  in a `Column`, `Row` or `Box`. An extension on a layout scope (`ColumnScope.X()`) is the only
  exception, and is still discouraged.
- `ConditionHoist`: When a layout's only child is a conditional, move the `if` outside the layout
  so an empty layout is never emitted.
- `content-slot-reused` / `ContentSlotReused`: Do not call the same content slot in more than one
  branch. Wrap it in `remember { movableContentOf { content() } }` first.
- `remember-content-missing-check` / `RememberContentMissing`: Always wrap `movableContentOf` and
  `movableContentWithReceiverOf` in `remember`.

### Effects

- `lambda-param-in-effect` / `LambdaParameterInRestartableEffect`: A lambda parameter used inside
  `LaunchedEffect`, `DisposableEffect` or `produceState` must either be a key of that effect or be
  read through `rememberUpdatedState`.
- `UnnecessaryLaunchedEffect`: When an effect block calls no suspending function, use keyed
  `SideEffect(key) { }` instead of `LaunchedEffect`. Requires Compose Runtime 1.12.0 or later; on
  older versions keep `LaunchedEffect`.
- `StaleRememberUpdatedStateInRemember`: Do not read a `rememberUpdatedState` value eagerly inside
  a `remember`, `rememberSaveable` or `retain` initializer. Defer the read into a lambda, or key
  the `remember` on the source value.

### Annotations

- `InvalidReadOnlyComposable`: A `@ReadOnlyComposable` must not emit UI or call effects. It may
  only call other read-only composables.
- `MissingReadOnlyComposable`: Mark a composable that only reads composition locals or other
  read-only composables with `@ReadOnlyComposable`.
- `MissingNonRestartableComposable`: Mark a `Unit` composable that only forwards its arguments to
  one other composable with `@NonRestartableComposable`.
- `UnnecessaryComposable`: Remove `@Composable` from a function that uses nothing from
  composition. Functions that own a composable slot parameter are exempt.

### Naming

- `naming-check` / `ComposableNaming`: A composable returning `Unit` is PascalCase. A composable
  returning a value is camelCase.
- `compositionlocal-naming` / `CompositionLocalNaming`: Name every `CompositionLocal` with the
  `Local` prefix: `LocalTheme`.
- `preview-annotation-naming` / `PreviewAnnotationNaming`: Name multipreview annotations with the
  `Previews` prefix: `@PreviewsLightDark`.
- `composable-annotation-naming` / `ComposableAnnotationNaming`: Name annotations tagged with
  `@ComposableTargetMarker` with the `Composable` suffix: `@MosaicComposable`.

### Dependencies and previews

- `vm-injection-check` / `ViewModelInjection`: Do not acquire a ViewModel in the body. Declare it
  as a parameter with a default: `viewModel: MyViewModel = viewModel()`.
- `compositionlocal-allowlist` / `CompositionLocalAllowlist`: Do not introduce a new
  `CompositionLocal` unless the project allowlists it. Prefer an explicit parameter.
- `preview-public-check` / `PreviewPublic`: Make `@Preview` composables `private`.

## Modifiers

- `modifier-missing-check` / `ModifierMissing`: Every public composable that emits UI takes a
  `modifier: Modifier` parameter.
- `modifier-without-default-check` / `ModifierWithoutDefault`: Default it to `Modifier`. Chain the
  component's own modifiers in the body, not in the default value.
- `modifier-naming` / `ModifierNaming`: Name the main one `modifier`. Name a subcomponent's
  `xModifier`, for example `headerModifier`.
- `modifier-not-used-at-root` / `ModifierNotUsedAtRoot`: Apply `modifier` to the root layout,
  first in the chain.
- `modifier-should-be-forwarded-to-every-branch` / `ModifierShouldBeForwardedToEveryBranch`: When
  a root-level `if` or `when` forwards `modifier` in one branch, forward it in every branch whose
  composable accepts one.
- `modifier-reused-check` / `ModifierReused`: Use the `modifier` parameter on exactly one layout
  node. Children start from a fresh `Modifier`.
- `modifier-clickable-order` / `ModifierClickableOrder`: Put `.clip()` and `.background()` before
  `.clickable()` so the ripple stays inside the shape.
- `modifier-composed-check` / `ModifierComposed`: Do not write custom modifiers with `composed {
  }`. Implement `Modifier.Node`.

## ComponentDefaults

- `defaults-visibility` / `DefaultsVisibility`: A component's `XDefaults` object has the same
  visibility as the component.

## Opt-in rules

These are off by default in the linters. Apply them only when the project has
enabled them or the user asks.

- `material-two` / `Material2`: Do not use Material 2 (`androidx.compose.material`). Use Material
  3.
- `unstable-collections` / `UnstableCollections`: Do not use `List`, `Set` or `Map` as composable
  parameter types. Use the kotlinx immutable collections or an `@Immutable` wrapper.
- `preview-naming` / `PreviewNaming`: Preview function names carry `Preview` as a suffix
  (default), a prefix, or anywhere, per project setting.
- `composable-nesting-depth-check` / `ComposableNestingDepth`: Keep content emitters at most 3
  levels deep inside one composable. Extract deeper sections into private composables.
""".trim()
