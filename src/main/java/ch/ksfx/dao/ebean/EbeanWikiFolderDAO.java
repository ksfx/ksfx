package ch.ksfx.dao.ebean;

import ch.ksfx.dao.WikiFolderDAO;
import ch.ksfx.model.wiki.WikiFolder;
import io.ebean.DB;
import io.ebean.ExpressionList;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanWikiFolderDAO implements WikiFolderDAO
{
    @Override
    public void saveOrUpdateWikiFolder(WikiFolder wikiFolder)
    {
        if (wikiFolder.getId() != null) {
            DB.update(wikiFolder);
        } else {
            DB.save(wikiFolder);
        }
    }

    @Override
    public void deleteWikiFolder(WikiFolder wikiFolder)
    {
        DB.delete(wikiFolder);
    }

    @Override
    public WikiFolder getWikiFolderForId(Long wikiFolderId)
    {
        return DB.find(WikiFolder.class, wikiFolderId);
    }

    @Override
    public List<WikiFolder> getFoldersForWiki(Long wikiId)
    {
        return DB.find(WikiFolder.class).where().eq("wiki.id", wikiId).orderBy().asc("name").findList();
    }

    @Override
    public WikiFolder getFolderByParentAndName(Long wikiId, Long parentFolderId, String name)
    {
        ExpressionList<WikiFolder> query = DB.find(WikiFolder.class).where().eq("wiki.id", wikiId).eq("name", name);

        if (parentFolderId != null) {
            query = query.eq("parent.id", parentFolderId);
        } else {
            query = query.isNull("parent");
        }

        return query.findOne();
    }
}
