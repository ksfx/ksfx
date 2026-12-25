package ch.ksfx.services.program;

import ch.ksfx.util.Console;

import java.util.function.Consumer;

/**
 * Collects a program's output lines and hands them to the run's console in batches - the console
 * appends to the database on every write, which a chatty program would turn into thousands of
 * updates. Used from the thread that owns the console (it is thread-bound).
 */
public class ConsoleBuffer implements Consumer<String>, AutoCloseable
{
    private final StringBuilder pending = new StringBuilder();
    private long lastFlush = 0;

    @Override
    public void accept(String line)
    {
        pending.append(line).append('\n');

        if (pending.length() > 4000 || System.currentTimeMillis() - lastFlush > 1000) {
            flush();
        }
    }

    public void flush()
    {
        if (pending.length() > 0) {
            Console.write(pending.toString());
            pending.setLength(0);
        }

        lastFlush = System.currentTimeMillis();
    }

    @Override
    public void close()
    {
        flush();
    }
}
