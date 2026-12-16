package ch.ksfx.dao.ebean.user;

import ch.ksfx.dao.user.RoleDAO;
import ch.ksfx.model.user.Role;
import io.ebean.DB;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class EbeanRoleDAO implements RoleDAO
{
    @Override
    public Role getRoleForId(Long roleId)
    {
        return DB.find(Role.class, roleId);
    }

    @Override
    public List<Role> getAllRoles()
    {
        return DB.find(Role.class).orderBy().asc("name").findList();
    }
}
