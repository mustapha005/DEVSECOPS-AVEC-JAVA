package ma.enset.devsecops;
 
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
 
@RestController
public class ApiController {
    @GetMapping("/api/public")
    public Map<String, String> welcome() {
        return Map.of("message", "Bienvenue");
    }
 
    @GetMapping("/api/admin/report")
    public Map<String, String> report() {
        return Map.of("report", "ADMIN_ONLY");
    }
}
