package ch.ksfx.dao.ebean;

import ch.ksfx.dao.IssueDAO;
import ch.ksfx.model.issues.Issue;
import ch.ksfx.model.issues.IssueStatus;
import io.ebean.DB;
import io.ebean.ExpressionList;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanIssueDAO implements IssueDAO
{
    @Override
    public void saveOrUpdateIssue(Issue issue)
    {
        if (issue.getId() != null) {
            DB.update(issue);
        } else {
            DB.save(issue);
        }
    }

    @Override
    public void deleteIssue(Issue issue)
    {
        DB.delete(issue);
    }

    @Override
    public Issue getIssueForId(Long issueId)
    {
        return DB.find(Issue.class, issueId);
    }

    @Override
    public Issue getIssueForTrackerAndNumber(Long issueTrackerId, Long number)
    {
        return DB.find(Issue.class).where().eq("issueTracker.id", issueTrackerId).eq("number", number).findOne();
    }

    @Override
    public long getMaxNumberForTracker(Long issueTrackerId)
    {
        Issue highest = DB.find(Issue.class).where().eq("issueTracker.id", issueTrackerId)
                .orderBy().desc("number").setMaxRows(1).findOneOrEmpty().orElse(null);

        return highest != null && highest.getNumber() != null ? highest.getNumber() : 0L;
    }

    @Override
    public List<Issue> getIssuesForTracker(Long issueTrackerId, List<IssueStatus> statuses)
    {
        return scoped(issueTrackerId, statuses).orderBy().desc("updatedAt").findList();
    }

    @Override
    public int countIssuesForTracker(Long issueTrackerId, List<IssueStatus> statuses)
    {
        return scoped(issueTrackerId, statuses).findCount();
    }

    private ExpressionList<Issue> scoped(Long issueTrackerId, List<IssueStatus> statuses)
    {
        ExpressionList<Issue> query = DB.find(Issue.class)
                .fetch("labels").fetch("assigneeUser").fetch("assigneeAgent")
                .where().eq("issueTracker.id", issueTrackerId);

        if (statuses != null && !statuses.isEmpty()) {
            query = query.in("status", statuses);
        }

        return query;
    }
}
