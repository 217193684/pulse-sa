package za.co.moneycoach.ui

/** Anything that changes data calls bump(); the open screen reloads. */
object Bus {
    @Volatile var listener: (() -> Unit)? = null
    fun bump() { listener?.invoke() }
}
