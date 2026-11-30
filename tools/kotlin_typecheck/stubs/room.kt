package androidx.room

@Target(AnnotationTarget.CLASS)
annotation class Entity(val tableName: String = "", vararg val indices: Index)

@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class Index(vararg val value: String, val unique: Boolean = false)

@Target(AnnotationTarget.FIELD, AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER)
annotation class PrimaryKey(val autoGenerate: Boolean = false)

@Target(AnnotationTarget.FIELD, AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER)
annotation class ColumnInfo(val name: String)

@Target(AnnotationTarget.CLASS)
annotation class Dao

@Target(AnnotationTarget.FUNCTION)
annotation class Query(val value: String)

@Target(AnnotationTarget.FUNCTION)
annotation class Insert(val onConflict: Int = 3)

@Target(AnnotationTarget.FUNCTION)
annotation class Update

@Target(AnnotationTarget.FUNCTION)
annotation class Delete

object OnConflictStrategy {
    const val REPLACE: Int = 1
    const val ABORT: Int = 3
    const val IGNORE: Int = 5
}

@Target(AnnotationTarget.CLASS)
annotation class Database(
    val entities: Array<kotlin.reflect.KClass<*>> = [],
    val version: Int = 1,
    val exportSchema: Boolean = true,
)

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class TypeConverters(vararg val value: kotlin.reflect.KClass<*>)

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class TypeConverter

abstract class RoomDatabase {
    open fun close() {}
    companion object
}

object Room {
    @JvmStatic
    fun <T : RoomDatabase> databaseBuilder(context: android.content.Context, klass: Class<T>, name: String): DatabaseBuilder<T> =
        DatabaseBuilder()
}

class DatabaseBuilder<T : RoomDatabase> {
    fun fallbackToDestructiveMigration(): DatabaseBuilder<T> = this
    fun build(): T = throw UnsupportedOperationException()
}
