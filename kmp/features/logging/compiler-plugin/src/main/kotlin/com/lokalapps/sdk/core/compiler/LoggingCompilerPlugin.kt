@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class, org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI::class)
package com.lokalapps.sdk.core.compiler

import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.ir.expressions.IrFunctionReference
import org.jetbrains.kotlin.ir.expressions.IrRichFunctionReference
import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.backend.common.lower.DeclarationIrBuilder
import org.jetbrains.kotlin.compiler.plugin.*
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.ir.builders.irCall
import org.jetbrains.kotlin.ir.builders.irString
import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.util.fqNameWhenAvailable
import org.jetbrains.kotlin.ir.visitors.IrElementTransformerVoid
import org.jetbrains.kotlin.ir.visitors.transformChildrenVoid

private val sdkIdKey = CompilerConfigurationKey<String>("Lokal SDK identity")
private val nicknameKey = CompilerConfigurationKey<String>("Lokal SDK nickname")
private val moduleKey = CompilerConfigurationKey<String>("Lokal SDK module")
private val enabledKey = CompilerConfigurationKey<String>("Lokal logging identifier enabled")

class LoggingCommandLineProcessor : CommandLineProcessor {
    override val pluginId = "com.lokalapps.sdk.core.logging"
    override val pluginOptions = listOf("sdkId", "nickname", "module", "identifierEnabled").map {
        CliOption(it, "value", "Lokal SDK $it", required = true)
    }
    override fun processOption(option: AbstractCliOption, value: String, configuration: CompilerConfiguration) {
        val key = when (option.optionName) {
            "sdkId" -> sdkIdKey
            "nickname" -> nicknameKey
            "module" -> moduleKey
            "identifierEnabled" -> enabledKey
            else -> error("Unknown Lokal logging option: ${option.optionName}")
        }
        configuration.put(key, value)
    }
}

class LoggingCompilerPluginRegistrar : CompilerPluginRegistrar() {
    override val pluginId = "com.lokalapps.sdk.core.logging"
    override val supportsK2 = true
    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        val enabled = configuration.get(enabledKey)?.toBooleanStrictOrNull()
            ?: error("Lokal logging requires identifierEnabled=true or false")
        val sdkId = requireNotNull(configuration.get(sdkIdKey))
        val nickname = requireNotNull(configuration.get(nicknameKey))
        require(sdkId.isNotBlank() && nickname.isNotBlank()) { "Lokal SDK identity and nickname must not be blank" }
        // Settings always get the SDK's ID: hiding the logging prefix mustn't make SDKs share a store.
        IrGenerationExtension.registerExtension(LoggingIrExtension(
            if (enabled) sdkId else "", if (enabled) nickname else "", configuration.get(moduleKey).orEmpty(), sdkId,
            configuration.get(CommonConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE)))
    }
}

private const val LOG = "com.lokalapps.sdk.core.logging.Log"
private val LOG_FUNCTIONS = setOf("d", "i", "w", "e", "nonFatal", "unexpected")
private const val SETTINGS = "com.lokalapps.sdk.core.settings.SdkSettings"
private val SETTINGS_FUNCTIONS = setOf(
    "string", "setString", "boolean", "setBoolean", "int", "setInt", "long", "setLong", "double", "setDouble", "keys", "clear",
)
private const val SECRETS = "com.lokalapps.sdk.core.settings.SdkSecrets"
private val SECRETS_FUNCTIONS = setOf("string", "setString", "keys", "clear")
private const val FILES = "com.lokalapps.sdk.core.settings.SdkFiles"
private val FILES_FUNCTIONS = setOf("read", "write", "delete", "names", "clear")

/** Whether [name] of [owner] is a call that needs the SDK's store: one of `SdkSettings`', `SdkSecrets`' or `SdkFiles`'. */
private fun isStoreFunction(owner: String?, name: String): Boolean =
    (owner == SETTINGS && name in SETTINGS_FUNCTIONS) || (owner == SECRETS && name in SECRETS_FUNCTIONS) ||
        (owner == FILES && name in FILES_FUNCTIONS)

/**
 * Gives an SDK's calls to Core its identity: `Log.i { … }` becomes `Log.iFromSdk(sdkId, nickname, module, …)`, and
 * `SdkSettings.string(key)` becomes `SdkSettings.stringFromSdk(settingsId, key)`. [sdkId] and [nickname] are blank
 * when the logging prefix is off; [settingsId] is always the SDK's ID.
 */
private class LoggingIrExtension(
    private val sdkId: String, private val nickname: String, private val module: String,
    private val settingsId: String, private val messages: MessageCollector,
) : IrGenerationExtension {
    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        moduleFragment.transformChildrenVoid(object : IrElementTransformerVoid() {
            private fun checkReference(function: org.jetbrains.kotlin.ir.symbols.IrFunctionSymbol?) {
                val declaration = function?.owner ?: return
                val owner = (declaration.parent as? IrClass)?.fqNameWhenAvailable?.asString() ?: return
                val name = declaration.name.asString()
                if (sdkId.isNotEmpty() && owner == LOG && name in LOG_FUNCTIONS) {
                    messages.report(CompilerMessageSeverity.ERROR,
                        "Lokal logging cannot attribute a Core Log function reference. Use a lambda containing a direct Log.$name call instead.")
                }
                if (isStoreFunction(owner, name)) {
                    val type = owner.substringAfterLast('.')
                    messages.report(CompilerMessageSeverity.ERROR,
                        "Lokal settings cannot find the SDK's store through a $type function reference. Use a lambda containing a direct $type.$name call instead.")
                }
            }
            override fun visitFunctionReference(expression: IrFunctionReference): IrExpression {
                checkReference(expression.symbol)
                return super.visitFunctionReference(expression)
            }
            override fun visitRichFunctionReference(expression: IrRichFunctionReference): IrExpression {
                checkReference(expression.reflectionTargetSymbol)
                return super.visitRichFunctionReference(expression)
            }
            override fun visitCall(expression: IrCall): IrExpression {
                expression.transformChildrenVoid(this)
                val original = expression.symbol.owner
                val owner = original.parent as? IrClass ?: return expression
                val ownerName = owner.fqNameWhenAvailable?.asString()
                val name = original.name.asString()
                if (isStoreFunction(ownerName, name)) return settingsCall(expression, owner, name)
                if (ownerName != LOG || name !in LOG_FUNCTIONS) return expression
                val target = owner.declarations.filterIsInstance<IrSimpleFunction>().single {
                    it.name.asString() == "${name}FromSdk" && it.parameters.size == original.parameters.size + 3
                }
                val builder = DeclarationIrBuilder(pluginContext, target.symbol, expression.startOffset, expression.endOffset)
                return builder.irCall(target.symbol).apply {
                    arguments[0] = expression.arguments[0] // Core Log dispatch receiver
                    arguments[1] = builder.irString(sdkId)
                    arguments[2] = builder.irString(nickname)
                    arguments[3] = builder.irString(module)
                    for (index in 1 until expression.arguments.size) arguments[index + 3] = expression.arguments[index]
                }
            }

            /** `SdkSettings.string(key)` becomes `SdkSettings.stringFromSdk(settingsId, key)`, and `SdkSecrets`' and `SdkFiles`' calls likewise. */
            private fun settingsCall(expression: IrCall, owner: IrClass, name: String): IrExpression {
                val original = expression.symbol.owner
                val target = owner.declarations.filterIsInstance<IrSimpleFunction>().single {
                    it.name.asString() == "${name}FromSdk" && it.parameters.size == original.parameters.size + 1
                }
                val builder = DeclarationIrBuilder(pluginContext, target.symbol, expression.startOffset, expression.endOffset)
                return builder.irCall(target.symbol).apply {
                    arguments[0] = expression.arguments[0] // SdkSettings', SdkSecrets' or SdkFiles' dispatch receiver
                    arguments[1] = builder.irString(settingsId)
                    for (index in 1 until expression.arguments.size) arguments[index + 1] = expression.arguments[index]
                }
            }
        })
    }
}
