package android.util

/**
 * 纯 JVM 单测桩：Media3 FlagSet/Player.Events 依赖 SparseBooleanArray，
 * 而 Android 单元测试默认桩类方法抛 RuntimeException("not mocked")。
 * 仅提供真实按键有序存储语义，不参与应用运行时与 Android 构建产物。
 */
class SparseBooleanArray : Cloneable {
    private val keys = ArrayList<Int>()
    private val values = ArrayList<Boolean>()

    constructor()

    constructor(initialCapacity: Int) : this()

    fun append(key: Int, value: Boolean) {
        if (keys.isNotEmpty() && key <= keys[keys.size - 1]) {
            put(key, value)
            return
        }
        keys.add(key)
        values.add(value)
    }

    fun put(key: Int, value: Boolean) {
        val index = indexOfKey(key)
        if (index >= 0) {
            values[index] = value
            return
        }
        var insertAt = 0
        while (insertAt < keys.size && keys[insertAt] < key) insertAt++
        keys.add(insertAt, key)
        values.add(insertAt, value)
    }

    fun get(key: Int): Boolean = get(key, false)

    fun get(key: Int, valueIfKeyNotFound: Boolean): Boolean {
        val index = indexOfKey(key)
        return if (index >= 0) values[index] else valueIfKeyNotFound
    }

    fun delete(key: Int) {
        val index = indexOfKey(key)
        if (index >= 0) removeAt(index)
    }

    fun removeAt(index: Int) {
        keys.removeAt(index)
        values.removeAt(index)
    }

    fun size(): Int = keys.size

    fun keyAt(index: Int): Int = keys[index]

    fun valueAt(index: Int): Boolean = values[index]

    fun setValueAt(index: Int, value: Boolean) {
        values[index] = value
    }

    fun indexOfKey(key: Int): Int = keys.binarySearch(key)

    fun indexOfValue(value: Boolean): Int {
        for (i in values.indices) if (values[i] == value) return i
        return -1
    }

    fun clear() {
        keys.clear()
        values.clear()
    }

    public override fun clone(): SparseBooleanArray {
        val copy = SparseBooleanArray(keys.size)
        for (i in keys.indices) copy.append(keys[i], values[i])
        return copy
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SparseBooleanArray) return false
        if (keys.size != other.keys.size) return false
        for (i in keys.indices) {
            if (keys[i] != other.keys[i] || values[i] != other.values[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = 1
        for (i in keys.indices) {
            result = 31 * result + keys[i]
            result = 31 * result + if (values[i]) 1 else 0
        }
        return result
    }
}
