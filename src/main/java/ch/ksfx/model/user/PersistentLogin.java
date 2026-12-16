package ch.ksfx.model.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Date;

/** One remember-me token series ("Angemeldet bleiben") - see EbeanPersistentTokenRepository. */
@Entity
@Table(name = "persistent_logins")
public class PersistentLogin
{
    @Id
    @Column(name = "series")
    private String series;
    @Column(name = "username")
    private String username;
    @Column(name = "token")
    private String token;
    @Column(name = "last_used")
    private Date lastUsed;

    public String getSeries() { return series; }
    public void setSeries(String series) { this.series = series; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }

    public Date getLastUsed() { return lastUsed; }
    public void setLastUsed(Date lastUsed) { this.lastUsed = lastUsed; }
}
