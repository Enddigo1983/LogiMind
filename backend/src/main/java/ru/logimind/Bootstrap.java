package ru.logimind;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Bootstrap implements ApplicationRunner {
    private final Store store;
    private final PasswordEncoder passwords;
    private final boolean demo;
    private final String adminPassword;
    private final String dbPassword;

    Bootstrap(Store store, PasswordEncoder passwords, @Value("${logimind.demo}") boolean demo,
        @Value("${BOOTSTRAP_ADMIN_PASSWORD:}") String adminPassword, @Value("${spring.datasource.password}") String dbPassword) {
        this.store=store; this.passwords=passwords; this.demo=demo; this.adminPassword=adminPassword; this.dbPassword=dbPassword;
    }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        if (!demo) {
            if (dbPassword.equals("logimind-local-db")) throw new IllegalStateException("Set a non-demo DB_PASSWORD");
            if (!adminPassword.isBlank()) {
                var count=store.db.queryForObject("SELECT count(*) FROM users",Long.class);
                if (count!=null && count==0) {
                    if (adminPassword.length()<12 || adminPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72) {
                        throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD needs 12 characters and at most 72 bytes");
                    }
                    account("admin",adminPassword,"Администратор","ADMIN");
                }
            }
            return;
        }
        if (!store.rows("SELECT id FROM users WHERE username='admin'").isEmpty()) return;
        account("admin","AdminDemo!2026","Анна Смирнова","ADMIN");
        account("analyst","AnalystDemo!2026","Алексей Волков","ANALYST");
        account("manager","ManagerDemo!2026","Мария Орлова","MANAGER");
        long admin=Store.number(store.one("SELECT id FROM users WHERE username='admin'"),"id");
        long process=store.id("INSERT INTO processes(name,description,created_by) VALUES (?,?,?)",
            "Обработка заказов склада","Склад интернет-магазина · демонстрационный справочник",admin);
        Object[][] activities={
            {"RECEIVING","Поступление",5,0,2},{"STOCK_CHECK","Проверка остатков",8,5,3},
            {"RESERVATION","Резервирование",6,4,2},{"PICKING","Сборка",22,8,7},
            {"QUALITY_CHECK","Контроль качества",9,6,3},{"PACKAGING","Упаковка",9,6,4},
            {"SHIPPING","Передача в доставку",6,7,3}
        };
        for (var a: activities) store.db.update("""
            INSERT INTO activities(process_id,code,name,normative_duration,normative_waiting,normative_cost) VALUES (?,?,?,?,?,?)
            """,process,a[0],a[1],a[2],a[3],a[4]);
        for (int i=1;i<=5;i++) store.db.update("""
            INSERT INTO resources(process_id,code,name,resource_type,hourly_cost) VALUES (?,?,?,?,?)
            """,process,"EMP0"+i,"Сотрудник "+i,"EMPLOYEE",30+i*2);
    }

    private void account(String name,String secret,String fullName,String role) {
        store.db.update("""
            INSERT INTO users(role_id,username,password_hash,full_name,email)
            VALUES ((SELECT id FROM roles WHERE name=?),?,?,?,?)
            """,role,name,passwords.encode(secret),fullName,name+"@logimind.example");
    }
}
