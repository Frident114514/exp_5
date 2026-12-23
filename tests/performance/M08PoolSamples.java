import com.sun.tools.attach.VirtualMachine;
import javax.management.ObjectName;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;
import java.time.Instant;

/** Sample Hikari JMX from a local verification JVM, for pairing with admin-latency.csv. */
class M08PoolSamples {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: java --add-modules jdk.attach file.java <pid> <samples>");
        var vm = VirtualMachine.attach(args[0]);
        String address;
        try {
            address = vm.startLocalManagementAgent();
        } finally {
            vm.detach();
        }
        try (var jmx = JMXConnectorFactory.connect(new JMXServiceURL(address))) {
            var server = jmx.getMBeanServerConnection();
            var pool = new ObjectName("com.zaxxer.hikari:type=Pool (HikariPool-1)");
            var metrics = new String[]{"ActiveConnections", "IdleConnections", "ThreadsAwaitingConnection", "TotalConnections"};
            System.out.println("at_utc,active,idle,pending,total");
            for (int i = 0; i < Integer.parseInt(args[1]); i++) {
                var sample = server.getAttributes(pool, metrics).asList();
                if (sample.size() != metrics.length) throw new IllegalStateException("Hikari metrics unavailable");
                System.out.println(Instant.now() + "," + sample.get(0).getValue() + "," + sample.get(1).getValue()
                        + "," + sample.get(2).getValue() + "," + sample.get(3).getValue());
                Thread.sleep(1000);
            }
        }
    }
}
