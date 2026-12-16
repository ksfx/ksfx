package ch.ksfx.dao.ebean;

import ch.ksfx.dao.WikiPageVersionDAO;
import ch.ksfx.model.wiki.WikiPageVersion;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanWikiPageVersionDAO implements WikiPageVersionDAO
{
    @Override
    public void saveWikiPageVersion(WikiPageVersion wikiPageVersion)
    {
        DB.save(wikiPageVersion);
    }

    @Override
    public WikiPageVersion getWikiPageVersionForId(Long wikiPageVersionId)
    {
        return DB.find(WikiPageVersion.class, wikiPageVersionId);
    }

    @Override
    public List<WikiPageVersion> getVersionsForPage(Long wikiPageId)
    {
        return DB.find(WikiPageVersion.class).fetch("editedByUser").fetch("editedByAgent")
                .where().eq("wikiPage.id", wikiPageId)
                .orderBy().desc("id")
                .findList();
    }

    @Override
    public WikiPageVersion getLatestVersionForPage(Long wikiPageId)
    {
        return DB.find(WikiPageVersion.class).fetch("editedByUser").fetch("editedByAgent")
                .where().eq("wikiPage.id", wikiPageId)
                .orderBy().desc("id")
                .setMaxRows(1)
                .findOneOrEmpty()
                .orElse(null);
    }
}
