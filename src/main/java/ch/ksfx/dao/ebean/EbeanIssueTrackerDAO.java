package ch.ksfx.dao.ebean;

import ch.ksfx.dao.IssueTrackerDAO;
import ch.ksfx.model.issues.IssueTracker;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanIssueTrackerDAO implements IssueTrackerDAO
{
    @Override
    public void saveOrUpdateIssueTracker(IssueTracker issueTracker)
    {
        if (issueTracker.getId() != null) {
            DB.update(issueTracker);
        } else {
            DB.save(issueTracker);
        }
    }

    @Override
    public void deleteIssueTracker(IssueTracker issueTracker)
    {
        DB.delete(issueTracker);
    }

    @Override
    public IssueTracker getIssueTrackerForId(Long issueTrackerId)
    {
        return DB.find(IssueTracker.class, issueTrackerId);
    }

    @Override
    public List<IssueTracker> getAllIssueTrackers()
    {
        return DB.find(IssueTracker.class).orderBy().asc("name").findList();
    }
}
