package ch.ksfx.dao.ebean;

import ch.ksfx.dao.WikiPageDAO;
import ch.ksfx.model.wiki.WikiPage;
import io.ebean.DB;
import io.ebean.ExpressionList;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanWikiPageDAO implements WikiPageDAO
{
    @Override
    public void saveOrUpdateWikiPage(WikiPage wikiPage)
    {
        if (wikiPage.getId() != null) {
            DB.update(wikiPage);
        } else {
            DB.save(wikiPage);
        }
    }

    @Override
    public void deleteWikiPage(WikiPage wikiPage)
    {
        DB.delete(wikiPage);
    }

    @Override
    public WikiPage getWikiPageForId(Long wikiPageId)
    {
        return DB.find(WikiPage.class, wikiPageId);
    }

    @Override
    public List<WikiPage> getAllWikiPages(Long wikiId)
    {
        return DB.find(WikiPage.class).where().eq("wiki.id", wikiId).orderBy().asc("title").findList();
    }

    @Override
    public WikiPage getPageForFolderAndSlug(Long wikiId, Long folderId, String slug)
    {
        ExpressionList<WikiPage> query = DB.find(WikiPage.class).where().eq("wiki.id", wikiId).eq("slug", slug);
        return scopeToFolder(query, folderId).findOne();
    }

    @Override
    public WikiPage getPageForFolderAndTitle(Long wikiId, Long folderId, String title)
    {
        ExpressionList<WikiPage> query = DB.find(WikiPage.class).where().eq("wiki.id", wikiId).eq("title", title);
        return scopeToFolder(query, folderId).findOne();
    }

    @Override
    public List<WikiPage> getChildPages(Long parentPageId)
    {
        return DB.find(WikiPage.class).where().eq("parentPage.id", parentPageId).orderBy().asc("title").findList();
    }

    private ExpressionList<WikiPage> scopeToFolder(ExpressionList<WikiPage> query, Long folderId)
    {
        return folderId != null ? query.eq("folder.id", folderId) : query.isNull("folder");
    }
}
