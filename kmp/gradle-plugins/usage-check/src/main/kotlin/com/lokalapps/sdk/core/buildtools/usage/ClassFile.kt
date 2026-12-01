package com.lokalapps.sdk.core.buildtools.usage

import java.io.ByteArrayInputStream
import java.io.DataInputStream

/** A field or method a class file names: [owner] is a class's internal name, such as `com/example/Log`. */
internal data class MemberRef(val owner: String, val name: String, val descriptor: String) {
    val isField: Boolean get() = !descriptor.startsWith("(")
}

/**
 * What one compiled class declares and what it names elsewhere, read from its bytes without loading it. Every class,
 * field and method that compiled code can reach is listed in the class file's constant pool, so no method body is read.
 */
internal class ClassFile(
    val name: String,
    val superName: String?,
    val interfaces: List<String>,
    /** The fields and methods declared here, as [memberKey]s. */
    val members: Set<String>,
    /** Every class named: in code, as a supertype, or in a field's or method's types. */
    val classRefs: Set<String>,
    val memberRefs: Set<MemberRef>,
) {
    companion object {
        fun memberKey(name: String, descriptor: String) = "$name $descriptor"

        fun parse(bytes: ByteArray): ClassFile {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            require(input.readInt() == 0xCAFEBABE.toInt()) { "Not a class file" }
            input.skipBytes(4) // minor and major version
            val count = input.readUnsignedShort()
            val text = arrayOfNulls<String>(count)
            val single = IntArray(count) // a class's name, or a method type's descriptor
            val pairs = arrayOfNulls<IntArray>(count) // class and name-and-type, or name and descriptor
            val tags = IntArray(count)
            var index = 1
            while (index < count) {
                val tag = input.readUnsignedByte()
                tags[index] = tag
                when (tag) {
                    UTF8 -> text[index] = input.readUTF()
                    INTEGER, FLOAT -> input.skipBytes(4)
                    LONG, DOUBLE -> { input.skipBytes(8); index++ } // these take two slots
                    CLASS, METHOD_TYPE -> single[index] = input.readUnsignedShort()
                    STRING, MODULE, PACKAGE -> input.skipBytes(2)
                    FIELD, METHOD, INTERFACE_METHOD, NAME_AND_TYPE -> pairs[index] = intArrayOf(input.readUnsignedShort(), input.readUnsignedShort())
                    METHOD_HANDLE -> input.skipBytes(3)
                    DYNAMIC, INVOKE_DYNAMIC -> input.skipBytes(4)
                    else -> error("Unknown constant pool tag $tag")
                }
                index++
            }
            fun utf8(at: Int) = text[at] ?: error("Constant $at isn't text")
            fun className(at: Int) = utf8(single[at])

            val classRefs = HashSet<String>()
            val memberRefs = HashSet<MemberRef>()
            for (at in 1 until count) {
                when (tags[at]) {
                    CLASS -> elementClass(className(at))?.let { classRefs += it }
                    METHOD_TYPE -> classesIn(utf8(single[at]), classRefs)
                    FIELD, METHOD, INTERFACE_METHOD -> {
                        val (owner, nameAndType) = pairs[at]!!
                        val (name, descriptor) = pairs[nameAndType]!!
                        classesIn(utf8(descriptor), classRefs)
                        // A method called on an array, such as clone(), belongs to Object.
                        val ownerName = className(owner)
                        if (!ownerName.startsWith("[")) memberRefs += MemberRef(ownerName, utf8(name), utf8(descriptor))
                    }
                }
            }

            input.skipBytes(2) // access flags
            val name = className(input.readUnsignedShort())
            val superName = input.readUnsignedShort().takeIf { it != 0 }?.let { className(it) }
            val interfaces = List(input.readUnsignedShort()) { className(input.readUnsignedShort()) }
            val members = HashSet<String>()
            repeat(2) { // fields, then methods
                repeat(input.readUnsignedShort()) {
                    input.skipBytes(2)
                    val memberName = utf8(input.readUnsignedShort())
                    val descriptor = utf8(input.readUnsignedShort())
                    members += memberKey(memberName, descriptor)
                    classesIn(descriptor, classRefs)
                    repeat(input.readUnsignedShort()) {
                        input.skipBytes(2)
                        input.skipBytes(input.readInt())
                    }
                }
            }
            classRefs -= name
            return ClassFile(name, superName, interfaces, members, classRefs, memberRefs)
        }

        /** The class an entry names: itself, or for an array of objects the element's; null for an array of primitives. */
        private fun elementClass(name: String): String? {
            if (!name.startsWith("[")) return name
            val element = name.trimStart('[')
            return if (element.startsWith("L")) element.substring(1, element.length - 1) else null
        }

        /** Adds each class a field or method descriptor mentions, such as `(Lcom/example/A;I)Lcom/example/B;`. */
        private fun classesIn(descriptor: String, into: MutableSet<String>) {
            var at = descriptor.indexOf('L')
            while (at >= 0) {
                // Outside a class name a descriptor holds only brackets and primitive codes, none of them 'L'.
                val end = descriptor.indexOf(';', at)
                if (end < 0) return
                into += descriptor.substring(at + 1, end)
                at = descriptor.indexOf('L', end)
            }
        }

        private const val UTF8 = 1
        private const val INTEGER = 3
        private const val FLOAT = 4
        private const val LONG = 5
        private const val DOUBLE = 6
        private const val CLASS = 7
        private const val STRING = 8
        private const val FIELD = 9
        private const val METHOD = 10
        private const val INTERFACE_METHOD = 11
        private const val NAME_AND_TYPE = 12
        private const val METHOD_HANDLE = 15
        private const val METHOD_TYPE = 16
        private const val DYNAMIC = 17
        private const val INVOKE_DYNAMIC = 18
        private const val MODULE = 19
        private const val PACKAGE = 20
    }
}
