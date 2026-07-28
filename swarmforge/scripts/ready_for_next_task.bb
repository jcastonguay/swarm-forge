#!/usr/bin/env bb

(ns ready-for-next-task
  (:require [babashka.fs :as fs]
            [babashka.process]
            [clojure.string :as str]))

(defn state-dir []
  (fs/path (System/getProperty "user.dir") ".swarmforge" "handoffs"))

(defn inbox-dir []
  (fs/path (state-dir) "inbox"))

(defn project-root []
  (let [cwd (fs/path (System/getProperty "user.dir"))]
    (if (fs/exists? (fs/path cwd ".swarmforge" "roles.tsv"))
      cwd
      (let [toplevel (:out (babashka.process/sh {:continue true} "git" "rev-parse" "--show-toplevel"))
            toplevel-path (when-not (str/blank? toplevel)
                            (fs/path (str/trim toplevel)))]
        (if (and toplevel-path (fs/exists? (fs/path toplevel-path ".swarmforge" "roles.tsv")))
          toplevel-path
          (let [common (:out (babashka.process/sh {:continue true} "git" "rev-parse" "--git-common-dir"))
                common-path (when-not (str/blank? common)
                              (let [path (fs/path (str/trim common))]
                                (if (fs/absolute? path) path (fs/absolutize path))))
                parent (some-> common-path fs/parent)]
            (when (and parent (fs/exists? (fs/path parent ".swarmforge" "roles.tsv")))
              parent)))))))

(defn pool-inbox []
  (when-let [role (not-empty (System/getenv "SWARMFORGE_ROLE"))]
    (when-let [root (project-root)]
      (some (fn [line]
              (let [fields (str/split line #"\t" -1)
                    pool (nth fields 7 nil)]
                (when (and (= role (first fields))
                           (not (str/blank? pool)))
                  (fs/path pool))))
            (str/split-lines (slurp (str (fs/path root ".swarmforge" "roles.tsv"))))))))

(defn timestamp []
  (.format java.time.format.DateTimeFormatter/ISO_INSTANT
           (java.time.Instant/now)))

(defn handoff-files [dir]
  (if (fs/exists? dir)
    (->> (fs/list-dir dir)
         (filter #(and (fs/regular-file? %) (str/ends-with? (fs/file-name %) ".handoff")))
         (sort-by #(fs/file-name %))
         vec)
    []))

(defn batch-dirs [dir]
  (if (fs/exists? dir)
    (->> (fs/list-dir dir)
         (filter #(and (fs/directory? %) (str/starts-with? (fs/file-name %) "batch_")))
         (sort-by #(fs/file-name %))
         vec)
    []))

(defn header-field [file field]
  (let [prefix (str field ": ")]
    (some (fn [line]
            (when (str/starts-with? line prefix)
              (subs line (count prefix))))
          (take-while (complement str/blank?) (str/split-lines (slurp (str file)))))))

(defn header-value [file field default]
  (or (header-field file field) default))

(defn body [file]
  (let [[_ body] (str/split (slurp (str file)) #"\n\n" 2)]
    (or body "")))

(defn set-header! [file field value]
  (let [lines (str/split-lines (slurp (str file)))
        prefix (str field ": ")
        tmp (fs/create-temp-file {:dir (fs/parent file) :prefix ".headers."})
        result (loop [remaining lines
                      out []
                      inserted? false
                      replaced? false]
                 (if-let [line (first remaining)]
                   (cond
                     (and (not inserted?) (str/blank? line))
                     (recur (next remaining)
                            (conj (cond-> out (not replaced?) (conj (str prefix value))) line)
                            true
                            replaced?)

                     (and (not inserted?) (str/starts-with? line prefix))
                     (recur (next remaining) (conj out (str prefix value)) inserted? true)

                     :else
                     (recur (next remaining) (conj out line) inserted? replaced?))
                   (cond-> out
                     (and (not inserted?) (not replaced?)) (conj (str prefix value)))))]
    (spit (str tmp) (str (str/join "\n" result) "\n"))
    (fs/move tmp file {:replace-existing true})))

(defn print-task [file]
  (let [task-name (header-field file "task")]
    (println "TASK:" (str file))
    (println "FROM:" (header-value file "from" "unknown"))
    (println "TYPE:" (header-value file "type" "unknown"))
    (println "PRIORITY:" (header-value file "priority" "50"))
    (when task-name
      (println "TASK_NAME:" task-name))
    (println "PAYLOAD:")
    (print (body file))))

(defn fail! [status & lines]
  (binding [*out* *err*]
    (doseq [line lines]
      (println line)))
  (System/exit status))

(defn claim-next!
  "Claims the first available file from source-dir into in-process-dir.
  A pool peer may move a file away between listing and claiming; those
  losses are skipped and the listing is retried until the queue is empty."
  [source-dir in-process-dir]
  (loop []
    (let [new-files (handoff-files source-dir)]
      (if (empty? new-files)
        (println "NO_TASK")
        (let [claimed (reduce
                       (fn [_ source-file]
                         (let [target-file (fs/path in-process-dir (fs/file-name source-file))]
                           (when (fs/exists? target-file)
                             (fail! 2 (str "AMBIGUOUS_TASK_STATE: target in-process file already exists: " target-file)))
                           (try
                             (fs/move source-file target-file)
                             (reduced target-file)
                             (catch java.nio.file.NoSuchFileException _ nil))))
                       nil
                       new-files)]
          (if claimed
            (do
              (set-header! claimed "dequeued_at" (timestamp))
              (print-task claimed))
            (recur)))))))

(defn -main []
  (let [inbox (inbox-dir)
        new-dir (fs/path inbox "new")
        in-process-dir (fs/path inbox "in_process")
        completed-dir (fs/path inbox "completed")
        source-dir (if-let [pool (pool-inbox)]
                     (fs/path pool "new")
                     new-dir)]
    (doseq [dir [new-dir in-process-dir completed-dir]]
      (fs/create-dirs dir))
    (let [in-process-batches (batch-dirs in-process-dir)
          in-process-files (handoff-files in-process-dir)]
      (when (seq in-process-batches)
        (fail! 2
               "TASK_IN_PROCESS_IS_BATCH: use ready_for_next.sh or done_with_current.sh."
               (str/join "\n" (map #(str "- " %) in-process-batches))))
      (when (> (count in-process-files) 1)
        (fail! 2
               "AMBIGUOUS_TASK_STATE: multiple tasks are already in process."
               (str/join "\n" (map #(str "- " %) in-process-files))))
      (if (= 1 (count in-process-files))
        (let [task-file (first in-process-files)]
          (set-header! task-file "dequeued_at" (timestamp))
          (print-task task-file))
        (claim-next! source-dir in-process-dir)))))

(-main)
