package co.yixiang.yshop.module.product.service.cocoflash.jackyun;

/** Explicit command-line entry point for the approved synthetic test sample. */
public final class JackyunTestReceipt {
    private JackyunTestReceipt() {}

    public static void main(String[] args) {
        if (args.length != 0) {
            System.out.println("TEST_ARGUMENTS_REJECTED");
            System.exit(2);
        }
        JackyunTestReader reader;
        try {
            reader = JackyunTestReader.fromEnvironment(System.getenv());
        } catch (IllegalArgumentException e) {
            System.out.println("result=CONFIG_REJECTED stage=PREFLIGHT attempts=0");
            System.exit(2);
            return;
        }
        try {
            var sample = reader.readSample();
            System.out.println("result=SCOPED_SAMPLE_READ stage=" + reader.stage()
                    + " attempts=" + reader.attempts() + " active=" + sample.active()
                    + " sku_status=" + sample.skuStatus()
                    + " stock_known=" + (sample.availableBoxes() != null)
                    + " stock_stage=" + reader.stockStage()
                    + " stock_diagnostic=" + reader.stockDiagnostic());
        } catch (JackyunTestReader.ReadFailure e) {
            System.out.println("result=READ_UNCONFIRMED stage=" + reader.stage()
                    + " attempts=" + reader.attempts() + " diagnostic=" + e.diagnostic());
            System.exit(3);
        } catch (Exception e) {
            System.out.println("result=READ_UNCONFIRMED stage=" + reader.stage()
                    + " attempts=" + reader.attempts() + " diagnostic=UNEXPECTED_FAILURE");
            System.exit(3);
        }
    }
}
