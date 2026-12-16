package ch.ksfx.dao.ebean;

import ch.ksfx.dao.IssueAssetDAO;
import ch.ksfx.model.issues.IssueAsset;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanIssueAssetDAO implements IssueAssetDAO
{
    @Override
    public void saveIssueAsset(IssueAsset issueAsset)
    {
        DB.save(issueAsset);
    }

    @Override
    public void deleteIssueAsset(IssueAsset issueAsset)
    {
        DB.delete(issueAsset);
    }

    @Override
    public IssueAsset getIssueAssetForId(Long issueAssetId)
    {
        return DB.find(IssueAsset.class, issueAssetId);
    }

    @Override
    public List<IssueAsset> getAssetsForIssue(Long issueId)
    {
        // select() deliberately leaves out `content` - same blob-loading trap as
        // EbeanWikiAssetDAO.getAssetsForPage, see that comment.
        return DB.find(IssueAsset.class)
                .select("fileName, contentType, fileSize, createdAt")
                .fetch("uploadedByUser").fetch("uploadedByAgent")
                .where().eq("issue.id", issueId)
                .orderBy().asc("id")
                .findList();
    }
}
