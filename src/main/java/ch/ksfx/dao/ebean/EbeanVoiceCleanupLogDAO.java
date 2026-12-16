package ch.ksfx.dao.ebean;

import ch.ksfx.dao.VoiceCleanupLogDAO;
import ch.ksfx.model.VoiceCleanupLog;
import io.ebean.DB;
import io.ebean.ExpressionList;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

@Service
public class EbeanVoiceCleanupLogDAO implements VoiceCleanupLogDAO
{
    @Override
    public void save(VoiceCleanupLog entry)
    {
        DB.save(entry);
    }

    @Override
    public List<VoiceCleanupLog> getSince(Date since)
    {
        ExpressionList<VoiceCleanupLog> query = DB.find(VoiceCleanupLog.class).fetch("agent").where();

        if (since != null) {
            query.ge("createdAt", since);
        }

        return query.orderBy("createdAt desc").findList();
    }
}
