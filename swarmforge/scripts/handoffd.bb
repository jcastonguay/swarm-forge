#!/usr/bin/env bb

(ns handoffd
  (:require [babashka.fs :as fs]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.string :as str]))

(def poll-ms 1000)
(def reap-every-ticks 15)
(def wake-message
  "You have new handoff mail. If idle, run ready_for_next.sh.")

(defn env-long [name fallback]
  (let [raw (System/getenv name)]
    (or (when raw
          (try
            (Long/parseLong (str/trim raw))
            (catch Exception _ nil)))
        fallback)))

(def lease-seconds (env-long "SWARMFORGE_LEASE_SECONDS" 3600))
(def max-attempts (env-long "SWARMFORGE_MAX_ATTEMPTS" 3))
(def notify-enabled? (not= "0" (System/getenv "SWARMFORGE_NOTIFY")))

(defn usage []
  (binding [*out* *err*]
    (println "Usage: handoffd.bb [--reap-once|--poll-once] <project-root>"))
  (System/exit 1))

(def run-mode (first *command-line-args*))
(def reap-once? (= "--reap-once" run-mode))
(def poll-once? (= "--poll-once" run-mode))

(def project-root
  (or (last *command-line-args*) (usage)))

(when (and (or reap-once? poll-once?) (< (count *command-line-args*) 2))
  (usage))

(def state-dir (fs/path project-root ".swarmforge"))
(def daemon-dir (fs/path state-dir "daemon"))
(def roles-file (fs/path state-dir "roles.tsv"))
(def pid-file (fs/path daemon-dir "handoffd.pid"))
(def stop-file (fs/path daemon-dir "stop"))
(def log-file (fs/path daemon-dir "handoffd.log"))
(def stopping-flag (atom false))

(defn now []
  (.format (java.time.format.DateTimeFormatter/ISO_INSTANT)
           (java.time.Instant/now)))

(defn log! [& parts]
  (fs/create-dirs daemon-dir)
  (spit (str log-file)
        (str (now) " " (str/join " " parts) "\n")
        :append true))

(defn read-lines [path]
  (when (fs/exists? path)
    (str/split-lines (slurp (str path)))))

(defn load-roles []
  (let [rows (vec
              (for [line (read-lines roles-file)
                    :when (not (str/blank? line))
                    :let [fields (str/split line #"\t")
                          [role worktree-name worktree-path session display agent receive-mode] fields
                          pool-inbox (let [value (nth fields 7 nil)]
                                       (when-not (str/blank? value) value))]]
                {:role role
                 :worktree-name worktree-name
                 :worktree-path worktree-path
                 :session session
                 :display display
                 :agent agent
                 :receive-mode (or receive-mode "task")
                 :pool-inbox pool-inbox}))
        by-role (reduce
                 (fn [acc row]
                   (update acc (:role row)
                           (fn [existing]
                             (if existing
                               (update existing :sessions conj (:session row))
                               (assoc row :sessions [(:session row)])))))
                 {}
                 rows)]
    {:rows rows :by-role by-role}))

(defn parse-message [path]
  (let [content (slurp (str path))
        [header body] (str/split content #"\n\n" 2)
        headers (into {}
                      (for [line (str/split-lines header)
                            :let [[k v] (str/split line #": " 2)]
                            :when (and k v)]
                        [k v]))]
    {:headers headers
     :body (or body "")
     :content content}))

(defn render-message [headers body]
  (let [preferred ["id" "from" "to" "recipient" "priority" "type" "role" "commit"
                   "message" "created_at" "enqueued_at" "dequeued_at" "requeued_at"
                   "attempts" "dead_lettered_at" "completed_at"]
        remaining (->> (keys headers)
                       (remove (set preferred))
                       sort)
        ordered (concat preferred remaining)]
    (str (str/join "\n"
                   (for [k ordered
                         :let [v (get headers k)]
                         :when v]
                     (str k ": " v)))
         "\n\n"
         body)))

(defn add-delivery-headers [message recipient]
  (-> message
      (assoc-in [:headers "recipient"] recipient)
      (assoc-in [:headers "enqueued_at"] (now))))

(defn target-path [role-info filename]
  (if-let [pool-inbox (:pool-inbox role-info)]
    (fs/path pool-inbox "new" filename)
    (fs/path (:worktree-path role-info)
             ".swarmforge" "handoffs" "inbox" "new" filename)))

(defn notify! [session]
  (when notify-enabled?
    (let [send-text (sh "zellij" "--session" session "action" "write-chars" wake-message)
          _ (Thread/sleep 150)
          send-enter (sh "zellij" "--session" session "action" "send-keys" "Enter")]
      (when-not (zero? (:exit send-text))
        (throw (ex-info "zellij send text failed" send-text)))
      (when-not (zero? (:exit send-enter))
        (throw (ex-info "zellij send Enter failed" send-enter))))))

(defn notify-all! [role-info]
  (doseq [session (:sessions role-info)]
    (try
      (notify! session)
      (catch Exception e
        (log! "notify-failed" (:role role-info) session (.getMessage e))))))

(defn move-with-collision [source target-dir]
  (fs/create-dirs target-dir)
  (let [base (fs/file-name source)
        target (fs/path target-dir base)]
    (if (fs/exists? target)
      (fs/move source
               (fs/path target-dir (str (now) "_" base))
               {:replace-existing false})
      (fs/move source target {:replace-existing false}))))

(defn fail! [path reason]
  (let [failed-dir (fs/path (fs/parent (fs/parent path)) "failed")]
    (log! "failed" (str path) reason)
    (spit (str path ".error") (str reason "\n"))
    (move-with-collision path failed-dir)))

(defn deliver! [by-role sender-row path]
  (let [filename (fs/file-name path)
        message (parse-message path)
        headers (:headers message)
        recipients (some-> (get headers "to") (str/split #",") seq)]
    (if-not recipients
      (fail! path "missing to header")
      (do
        (doseq [recipient recipients]
          (let [role-info (get by-role recipient)]
            (when-not role-info
              (throw (ex-info (str "unknown recipient " recipient) {:recipient recipient})))
            (let [target (target-path role-info filename)
                  delivered (add-delivery-headers message recipient)]
              (fs/create-dirs (fs/parent target))
              (when-not (fs/exists? target)
                (spit (str target) (render-message (:headers delivered) (:body delivered))))
              (if (:pool-inbox role-info)
                (notify-all! role-info)
                (notify! (:session role-info))))))
        (move-with-collision path
                             (fs/path (:worktree-path sender-row)
                                      ".swarmforge" "handoffs" "sent"))
        (log! "delivered" (str path))))))

(defn outbox-files [role-info]
  (let [outbox (fs/path (:worktree-path role-info) ".swarmforge" "handoffs" "outbox")]
    (when (fs/exists? outbox)
      (->> (fs/list-dir outbox)
           (filter #(and (fs/regular-file? %)
                         (str/ends-with? (fs/file-name %) ".handoff")))
           (sort-by #(fs/file-name %))))))

(defn update-headers! [path f]
  (let [message (parse-message path)
        headers (f (:headers message))
        temp (fs/path (fs/parent path) (str (fs/file-name path) ".tmp"))]
    (spit (str temp) (render-message headers (:body message)))
    (fs/move temp path {:replace-existing true})))

(defn stale? [dequeued-at]
  (let [parsed (try
                 (java.time.Instant/parse dequeued-at)
                 (catch Exception _
                   (log! "reap-skip unparseable dequeued_at" dequeued-at)
                   nil))]
    (boolean
     (and parsed
          (.isAfter (java.time.Instant/now)
                    (.plusSeconds parsed lease-seconds))))))

(defn attempts-of [headers]
  (or (try
        (Long/parseLong (str/trim (get headers "attempts" "0")))
        (catch Exception _ nil))
      0))

(defn requeue! [path new-dir]
  (update-headers! path
                   (fn [headers]
                     (-> headers
                         (assoc "attempts" (str (inc (attempts-of headers))))
                         (assoc "requeued_at" (now)))))
  (move-with-collision path new-dir)
  (log! "requeued" (str path)))

(defn dead-letter! [path dl-dir]
  (update-headers! path #(assoc % "dead_lettered_at" (now)))
  (move-with-collision path dl-dir)
  (log! "dead-lettered" (str path)))

(defn reap-stale-file!
  "Returns true when the file was requeued (caller may notify)."
  [path new-dir dl-dir]
  (let [headers (:headers (parse-message path))
        dequeued-at (get headers "dequeued_at")]
    (cond
      (nil? dequeued-at) false
      (not (stale? dequeued-at)) false
      (>= (attempts-of headers) max-attempts) (do (dead-letter! path dl-dir) false)
      :else (do (requeue! path new-dir) true))))

(defn handoff-members [dir]
  (->> (fs/list-dir dir)
       (filter #(and (fs/regular-file? %)
                     (str/ends-with? (fs/file-name %) ".handoff")))
       (sort-by #(fs/file-name %))))

(defn reap-batch!
  "Returns true when any member was requeued."
  [batch-dir new-dir dl-dir]
  (let [members (handoff-members batch-dir)
        member-headers (map #(:headers (parse-message %)) members)
        dequeued-ats (map #(get % "dequeued_at") member-headers)]
    (cond
      (empty? members)
      (do (log! "reap-skip empty batch" (str batch-dir)) false)

      (some nil? dequeued-ats)
      false

      (not (stale? (last (sort dequeued-ats))))
      false

      :else
      (let [requeued (doall
                      (for [[member headers] (map vector members member-headers)]
                        (if (>= (attempts-of headers) max-attempts)
                          (do (dead-letter! member dl-dir) false)
                          (do (requeue! member new-dir) true))))]
        (fs/delete batch-dir)
        (boolean (some true? requeued))))))

(defn reap-role! [row sessions]
  (let [inbox (fs/path (:worktree-path row) ".swarmforge" "handoffs" "inbox")
        in-process (fs/path inbox "in_process")
        new-dir (if-let [pool (:pool-inbox row)]
                  (fs/path pool "new")
                  (fs/path inbox "new"))
        dl-dir (if-let [pool (:pool-inbox row)]
                 (fs/path pool "dead_letter")
                 (fs/path inbox "dead_letter"))]
    (when (fs/exists? in-process)
      (let [entries (sort-by #(fs/file-name %) (fs/list-dir in-process))
            results (doall
                     (for [entry entries]
                       (cond
                         (and (fs/regular-file? entry)
                              (str/ends-with? (fs/file-name entry) ".handoff"))
                         (reap-stale-file! entry new-dir dl-dir)

                         (and (fs/directory? entry)
                              (str/starts-with? (fs/file-name entry) "batch_"))
                         (reap-batch! entry new-dir dl-dir)

                         :else false)))]
        (when (some true? results)
          (doseq [session sessions]
            (try
              (notify! session)
              (catch Exception e
                (log! "reap-notify-failed" (:role row) session (.getMessage e))))))))))

(defn reap-once! []
  (let [{:keys [rows by-role]} (load-roles)]
    (doseq [row rows]
      (try
        (reap-role! row (get-in by-role [(:role row) :sessions]))
        (catch Exception e
          (log! "reap-error" (:role row) (.getMessage e)))))))

(defn should-stop? []
  (or @stopping-flag (fs/exists? stop-file)))

(defn sleep-poll! [ms]
  (loop [remaining ms]
    (when (and (pos? remaining) (not (should-stop?)))
      (let [step (min remaining 100)]
        (Thread/sleep step)
        (recur (- remaining step))))))

(defn poll-once! []
  (when-not (should-stop?)
    (let [{:keys [rows by-role]} (load-roles)]
      (doseq [row rows
              path (or (outbox-files row) [])
              :while (not (should-stop?))]
        (try
          (deliver! by-role row path)
          (catch Exception e
            (log! "error" (str path) (.getMessage e))
            (try
              (fail! path (.getMessage e))
              (catch Exception nested
                (log! "failed-to-archive" (str path) (.getMessage nested))))))))))

(defn shutdown! []
  (reset! stopping-flag true)
  (try
    (fs/delete-if-exists pid-file)
    (log! "stopped")
    (catch Exception _ nil)))

(defn -main []
  (fs/create-dirs daemon-dir)
  (fs/delete-if-exists stop-file)
  (spit (str pid-file) (str (.pid (java.lang.ProcessHandle/current)) "\n"))
  (.addShutdownHook (Runtime/getRuntime) (Thread. shutdown!))
  (log! "started")
  (try
    (loop [tick 1]
      (when (not (should-stop?))
        (poll-once!)
        (when (zero? (mod tick reap-every-ticks))
          (reap-once!))
        (sleep-poll! poll-ms)
        (recur (inc tick))))
    (finally
      (fs/delete-if-exists pid-file)
      (log! "stopped"))))

(cond
  reap-once? (reap-once!)
  poll-once? (poll-once!)
  :else (-main))
