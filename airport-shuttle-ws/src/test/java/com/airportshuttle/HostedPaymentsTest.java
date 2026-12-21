package com.airportshuttle;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static com.airportshuttle.HostedPayments.Result.*;
import static org.assertj.core.api.Assertions.assertThat;

class HostedPaymentsTest {
    private final ObjectMapper json=new ObjectMapper();
    private final HostedPayments gateway=new HostedPayments(new MockEnvironment()
        .withProperty("PAYDUNYA_MASTER_KEY","fixture"),json);

    @Test void waveRequiresMatchingPaidSession(){
        var response=json.createObjectNode().put("id","session").put("client_reference","booking")
            .put("amount","2300").put("currency","XOF").put("checkout_status","complete");
        assertThat(gateway.check(response,true,"booking","session",2300)).isEqualTo(PENDING);
        response.put("payment_status","succeeded");
        assertThat(gateway.check(response,true,"booking","session",2300)).isEqualTo(PAID);
        assertThat(gateway.check(response,true,"other","session",2300)).isEqualTo(REVIEW);
        assertThat(gateway.check(response,true,"booking","session",2301)).isEqualTo(REVIEW);
        response.put("currency","USD");
        assertThat(gateway.check(response,true,"booking","session",2300)).isEqualTo(REVIEW);
    }

    @Test void hostedInvoiceRequiresMerchantAndExactBooking() throws Exception{
        var response=json.createObjectNode().put("mode","live").put("status","completed").put("response_code","00");
        response.putObject("invoice").put("total_amount",1500);
        response.putObject("custom_data").put("checkout_id","booking");
        assertThat(gateway.check(response,false,"booking","invoice",1500)).isEqualTo(REVIEW);
        response.put("hash",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest("fixture".getBytes(StandardCharsets.UTF_8))));
        assertThat(gateway.check(response,false,"booking","invoice",1500)).isEqualTo(PAID);
        assertThat(gateway.check(response,false,"booking","invoice",1000)).isEqualTo(REVIEW);
        assertThat(gateway.check(response,false,"other","invoice",1500)).isEqualTo(REVIEW);
        response.put("mode","test");
        assertThat(gateway.check(response,false,"booking","invoice",1500)).isEqualTo(REVIEW);
    }
}
