package ch.ksfx.dao;

import ch.ksfx.model.VoiceCleanupLog;

import java.util.Date;
import java.util.List;

public interface VoiceCleanupLogDAO
{
    public void save(VoiceCleanupLog entry);

    /** All attempts since the given time (null = all), newest first. */
    public List<VoiceCleanupLog> getSince(Date since);
}
