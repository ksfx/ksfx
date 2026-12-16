package ch.ksfx.dao.ebean;

import ch.ksfx.dao.IssueLabelDAO;
import ch.ksfx.model.issues.IssueLabel;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanIssueLabelDAO implements IssueLabelDAO
{
    @Override
    public void saveOrUpdateIssueLabel(IssueLabel issueLabel)
    {
        if (issueLabel.getId() != null) {
            DB.update(issueLabel);
        } else {
            DB.save(issueLabel);
        }
    }

    @Override
    public void deleteIssueLabel(IssueLabel issueLabel)
    {
        DB.delete(issueLabel);
    }

    @Override
    public IssueLabel getIssueLabelForId(Long issueLabelId)
    {
        return DB.find(IssueLabel.class, issueLabelId);
    }

    @Override
    public List<IssueLabel> getLabelsForTracker(Long issueTrackerId)
    {
        return DB.find(IssueLabel.class).where().eq("issueTracker.id", issueTrackerId).orderBy().asc("name").findList();
    }

    @Override
    public IssueLabel getLabelForTrackerAndName(Long issueTrackerId, String name)
    {
        return DB.find(IssueLabel.class).where().eq("issueTracker.id", issueTrackerId).eq("name", name).findOne();
    }
}
