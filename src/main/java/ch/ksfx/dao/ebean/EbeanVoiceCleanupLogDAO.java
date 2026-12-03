package ch.ksfx.dao.ebean;

import ch.ksfx.dao.VoiceCleanupLogDAO;
import ch.ksfx.model.VoiceCleanupLog;
import io.ebean.Ebean;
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
        Ebean.save(entry);
    }

    @Override
    public List<VoiceCleanupLog> getSince(Date since)
    {
        ExpressionList<VoiceCleanupLog> query = Ebean.find(VoiceCleanupLog.class).fetch("agent").where();

        if (since != null) {
            query.ge("createdAt", since);
        }

        return query.orderBy("createdAt desc").findList();
    }
}
