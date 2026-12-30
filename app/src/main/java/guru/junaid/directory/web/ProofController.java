package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Proof;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProofController {

    private final Proof proof;

    ProofController(Proof proof) {
        this.proof = proof;
    }

    @GetMapping("/proof")
    ProofView proof() {
        var isTrustworthy = !RebuildView.isUnfinished(proof.rebuild().state());

        return ProofView.of(isTrustworthy ? proof.sync() : null, proof.connector());
    }
}
