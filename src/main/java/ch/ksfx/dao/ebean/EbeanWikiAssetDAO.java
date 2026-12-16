package ch.ksfx.dao.ebean;

import ch.ksfx.dao.WikiAssetDAO;
import ch.ksfx.model.wiki.WikiAsset;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanWikiAssetDAO implements WikiAssetDAO
{
    @Override
    public void saveWikiAsset(WikiAsset wikiAsset)
    {
        DB.save(wikiAsset);
    }

    @Override
    public void deleteWikiAsset(WikiAsset wikiAsset)
    {
        DB.delete(wikiAsset);
    }

    @Override
    public WikiAsset getWikiAssetForId(Long wikiAssetId)
    {
        return DB.find(WikiAsset.class, wikiAssetId);
    }

    @Override
    public List<WikiAsset> getAssetsForPage(Long wikiPageId)
    {
        // select() deliberately leaves out `content` - an attachment listing needs names/sizes/
        // uploaders, not megabytes of blob per row.
        return DB.find(WikiAsset.class)
                .select("fileName, contentType, fileSize, createdAt")
                .fetch("uploadedByUser").fetch("uploadedByAgent")
                .where().eq("wikiPage.id", wikiPageId)
                .orderBy().asc("id")
                .findList();
    }
}
