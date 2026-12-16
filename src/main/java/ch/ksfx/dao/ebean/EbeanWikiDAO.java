package ch.ksfx.dao.ebean;

import ch.ksfx.dao.WikiDAO;
import ch.ksfx.model.wiki.Wiki;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanWikiDAO implements WikiDAO
{
    @Override
    public void saveOrUpdateWiki(Wiki wiki)
    {
        if (wiki.getId() != null) {
            DB.update(wiki);
        } else {
            DB.save(wiki);
        }
    }

    @Override
    public void deleteWiki(Wiki wiki)
    {
        DB.delete(wiki);
    }

    @Override
    public Wiki getWikiForId(Long wikiId)
    {
        return DB.find(Wiki.class, wikiId);
    }

    @Override
    public List<Wiki> getAllWikis()
    {
        return DB.find(Wiki.class).orderBy().asc("name").findList();
    }
}
