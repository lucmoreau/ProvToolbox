//! The database stopped under the server, and started again: in a test binary of its own, for the cluster is this binary's.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
mod support;

use common::driver::bean;
use provstore::descriptor::Template;
use support::{call, submit};

#[test]
fn without_its_database_the_server_says_so_and_with_it_again_it_records() {
    support::run(without_its_database_the_server_says_so_and_with_it_again_it_records_);
}

async fn without_its_database_the_server_says_so_and_with_it_again_it_records_() {
    let Some((config, catalogue)) = common::installed("outage", common::library("plead")) else { return };
    let cluster = common::cluster().unwrap();
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let mut running = support::start(config.connections(3), &catalogue, support::config()).await;
    let address = running.address.clone();

    // every connection of the pool used once, so that each is one that the stop cuts
    let mut before = Vec::new();
    for n in 0..6 {
        let answer = submit(&address, "nil", Some(&format!("before-{n}")), &bean(&fqn, simple, n, false)).await;
        assert_eq!(answer.status, 200, "{}", answer.body);
        before.push(answer.json());
    }
    assert_eq!(call(&address, "GET", "/health", &[], "").await.status, 200);

    cluster.stop();
    let health = call(&address, "GET", "/health", &[], "").await;
    assert_eq!(health.status, 503, "{}", health.body);
    let refused = submit(&address, "nil", Some("during"), &bean(&fqn, simple, 10, false)).await;
    assert_eq!(refused.status, 503, "{}", refused.body);
    assert_eq!(call(&address, "GET", &format!("/template/{fqn}/1.csv"), &[], "").await.status, 503);

    cluster.start();
    // what was cut is replaced as it is found: the server answers again without being started again
    let mut healthy = false;
    for _ in 0..20 {
        if call(&address, "GET", "/health", &[], "").await.status == 200 {
            healthy = true;
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(200)).await;
    }
    assert!(healthy, "the server finds its database again");
    // the submission that was refused, sent again under its key: recorded once
    let again = submit(&address, "nil", Some("during"), &bean(&fqn, simple, 10, false)).await;
    assert_eq!(again.status, 200, "{}", again.body);
    let once_more = submit(&address, "nil", Some("during"), &bean(&fqn, simple, 10, false)).await;
    assert_eq!((once_more.status, once_more.json()), (200, again.json()));
    // and one from before the stop, sent again: its first answer
    let replayed = submit(&address, "nil", Some("before-2"), &bean(&fqn, simple, 2, false)).await;
    assert_eq!((replayed.status, replayed.json()), (200, before[2].clone()));
    let client = common::client("outage").await;
    assert_eq!(common::count(&client, simple.name.as_str()).await, 7);
    for _ in 0..8 {
        assert_eq!(call(&address, "GET", &format!("/template/{fqn}/1.csv"), &[], "").await.status, 200);
    }
    running.stop().await;
}
