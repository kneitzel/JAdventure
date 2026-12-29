package org.jadv.client;

import de.jadventure.world.content.authoring.AuthoringBalance;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Native locked-share, unsaved factor and draft-only combat workflow against the bundled authoring world. */
public final class WorldEditorBalanceCheck extends EditorNativeDriver {
    private static final String HARE="NPCs/Settlements/Hare.json";
    private static final String PROFILE="Balancing/Start.json";
    private final Path project;

    private WorldEditorBalanceCheck(Path evidence,Path project) { super(evidence,project); this.project=project; }

    /** @param args disposable evidence directory and checked bundled world source */
    public static void main(String[] args) throws Exception {
        requirePrivateProfile();
        var evidence=Files.createDirectories(Path.of(args[0]));
        var project=evidence.resolve("world");
        copyWorld(Path.of(args[1]),project);
        new WorldEditorBalanceCheck(evidence,project).launch();
    }

    @Override void scenario() throws Exception {
        choose(HARE);
        click("balance-view");
        click("balance-lock:damage");
        adjust("health",95);
        await("impossible locked allocation recognized",()->status().contains("nicht erreichbar"));
        require(json(project.resolve(HARE)).path("allocationPercent").path("health").asInt()==30,"impossible adjustment touched the project");
        adjust("health",31);
        await("a real slider release distributes exactly 100%",()->status().equals("Verteilung · 100 %."));
        capture("balance-sliders");
        click("save");
        await("real candidate saved",()->json(project.resolve(HARE)).path("allocationPercent").path("health").asInt()==31);
        var saved=AuthoringBalance.percentages(json(project.resolve(HARE)).path("allocationPercent"));
        require(saved.get("damage").compareTo(BigDecimal.valueOf(20))==0,"locked damage changed");
        require(AuthoringBalance.sum(saved.values()).compareTo(BigDecimal.valueOf(100))==0,"saved total did not equal 100");

        choose(PROFILE);
        click("balance-view");
        replace("balance-block-factor","0.30");
        click("balance-factor-apply");
        await("factor applied to draft",()->status().equals("Blockfaktor aktualisiert."));
        require(json(project.resolve(PROFILE)).path("items").path("blockPointsPerBudgetUnit").decimalValue()
                .compareTo(new BigDecimal(".25"))==0,"factor edit saved without confirmation");
        capture("balance-classes");
        click("balance-section:stock");
        capture("balance-stock-unavailable");
        click("balance-section:combat");
        click("balance-run");
        await("native simulation status",()->status().contains("Kampfpro"));
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(76);
        String current;
        while ((current=status()).equals("Kampfprobe läuft …") && System.nanoTime()<deadline) Thread.sleep(150);
        require(current.startsWith("Kampfbericht enthält Warnungen") || current.equals("Kampfbericht ist geprüft."),current);
        require(json(project.resolve(PROFILE)).path("items").path("blockPointsPerBudgetUnit").decimalValue()
                .compareTo(new BigDecimal(".25"))==0,"combat simulation touched saved profile");
        capture("balance-combat");
        System.out.println("BALANCE_NATIVE locked exact 100 impossible unchanged unsaved factor missing stock actual CLI-backed combat");
    }

    private String status() throws Exception { return rendered(app::balanceStatus); }

    private void choose(String definition) throws Exception {
        replace("filter",definition);
        click("node:"+json(project.resolve(definition)).path("id").asText());
        required("balance-view");
    }

    private void adjust(String key,int percent) throws Exception {
        var slider=required("balance-share:"+key);
        drag((int)slider.getCenterX(),(int)slider.getCenterY(),
                slider.x+(int)Math.round(slider.width*percent/100.0),(int)slider.getCenterY());
    }
}
