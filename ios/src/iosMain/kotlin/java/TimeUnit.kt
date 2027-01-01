package java.util.concurrent

enum class TimeUnit(private val millis: Long) {
    MILLISECONDS(1), SECONDS(1000), MINUTES(60_000);

    fun toMillis(amount: Long): Long = amount * millis
}
