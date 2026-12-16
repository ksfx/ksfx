package ch.ksfx.dao.ebean;

import ch.ksfx.dao.ApiClientDAO;
import ch.ksfx.model.ApiClient;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanApiClientDAO implements ApiClientDAO
{
    @Override
    public void saveOrUpdateApiClient(ApiClient apiClient)
    {
        if (apiClient.getId() != null) {
            DB.update(apiClient);
        } else {
            DB.save(apiClient);
        }
    }

    @Override
    public void deleteApiClient(ApiClient apiClient)
    {
        DB.delete(apiClient);
    }

    @Override
    public List<ApiClient> getAllApiClients()
    {
        return DB.find(ApiClient.class).orderBy().asc("name").findList();
    }

    @Override
    public ApiClient getApiClientForId(Long id)
    {
        return DB.find(ApiClient.class, id);
    }

    @Override
    public ApiClient getApiClientForToken(String apiToken)
    {
        return DB.find(ApiClient.class).where().eq("apiToken", apiToken).findOne();
    }
}
